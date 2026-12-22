#!/usr/bin/env python3
"""把线上 Jenkinsfile 精简成 cdCore 短版，同时生成等价校验脚本。
用法：shorten.py <live-config 目录> <输出目录>
"""
import re, html, glob, os, sys

STACK_OF = {'goCdPipeline': 'go', 'phpCdPipeline': 'php', 'pythonCdPipeline': 'python', 'nextjsCdPipeline': 'nextjs'}
PROD_BRANCH = {'go': 'master', 'python': 'master', 'php': 'main', 'nextjs': 'main'}
TARGETS = {
    'test-214': dict(host='10.0.80.214', sshUser='deploy', sshCredential='vega-test-ssh', platform='linux/amd64'),
    'test-155': dict(host='10.0.30.155', sshUser='hadoop', sshCredential='martech-test-ssh', platform='linux/amd64'),
    'prod-5': dict(host='10.0.10.5', sshUser='deploy', sshCredential='prod-deploy-ssh', platform='linux/arm64'),
    'prod-8': dict(host='10.0.10.8', sshUser='deploy', sshCredential='prod-deploy-ssh', platform='linux/amd64'),
    'prod-200': dict(host='10.0.10.200', sshPort='22', sshUser='deploy', sshCredential='prod-deploy-ssh', platform='linux/amd64'),
    'backup-mini': dict(host='113.105.118.50', sshPort='22000', sshUser='mario', sshCredential='prod-deploy-ssh', platform='linux/arm64'),
    'prod-tencent': dict(host='100.105.26.78', sshPort='8722', sshUser='deploy', sshCredential='prod-ssh', platform='linux/amd64'),
    'ecs-01': dict(host='100.117.56.110', sshUser='deploy', sshCredential='prod-deploy-ssh', platform='linux/amd64'),
}
CN = 'moyoung-cn-guangzhou.cr.volces.com'


def match_bracket(s, i):
    """s[i] 是 ( [ {，返回配对位置；跳过字符串和注释。"""
    pairs = {'(': ')', '[': ']', '{': '}'}
    stack = []
    j = i
    n = len(s)
    while j < n:
        c = s[j]
        if c in '\'"':
            if s.startswith(c * 3, j):
                k = s.index(c * 3, j + 3)
                j = k + 3
                continue
            k = j + 1
            while s[k] != c:
                k += 2 if s[k] == '\\' else 1
            j = k + 1
            continue
        if s.startswith('//', j):
            j = s.index('\n', j) if '\n' in s[j:] else n
            continue
        if s.startswith('/*', j):
            j = s.index('*/', j) + 2
            continue
        if c in pairs:
            stack.append(pairs[c])
        elif c in ')]}':
            if not stack or stack.pop() != c:
                raise ValueError('bracket mismatch at %d' % j)
            if not stack:
                return j
        j += 1
    raise ValueError('unclosed')


def split_entries(body):
    """顶层按逗号切分 map 内容，保留每项原文（含前置注释和空行）。返回 [(key, text)]，key=None 表示纯注释/空白。"""
    items = []
    j = 0
    n = len(body)
    start = 0
    depth = 0
    while j < n:
        c = body[j]
        if c in '\'"':
            if body.startswith(c * 3, j):
                j = body.index(c * 3, j + 3) + 3
                continue
            k = j + 1
            while body[k] != c:
                k += 2 if body[k] == '\\' else 1
            j = k + 1
            continue
        if body.startswith('//', j):
            j = body.index('\n', j) if '\n' in body[j:] else n
            continue
        if body.startswith('/*', j):
            j = body.index('*/', j) + 2
            continue
        if c in '([{':
            depth += 1
        elif c in ')]}':
            depth -= 1
        elif c == ',' and depth == 0:
            items.append(body[start:j + 1])
            start = j + 1
        j += 1
    items.append(body[start:])
    out = []
    for t in items:
        # 去掉前置注释行后取 key
        code = re.sub(r'(?m)^\s*//.*$', '', t)
        m = re.match(r'\s*([A-Za-z_]\w*)\s*:', code)
        out.append((m.group(1) if m else None, t))
    return out


def lit(v):
    v = v.strip().rstrip(',').strip()
    m = re.match(r"^'([^']*)'$", v) or re.match(r'^"([^"$]*)"$', v)
    if m:
        return m.group(1)
    if v in ('true', 'false'):
        return v
    if re.match(r'^\d+$', v):
        return v
    return None


def value_of(text):
    code = re.sub(r'(?m)^\s*//.*$', '', text)
    m = re.match(r'\s*[A-Za-z_]\w*\s*:\s*(.*)$', code, re.S)
    return m.group(1) if m else ''


def shorten_env_map(text, key):
    """text 是 `key: [ ... ],` 项。去掉与 target 一致的连接字段。"""
    v = value_of(text)
    v = v.strip()
    if not v.startswith('['):
        return text
    end = match_bracket(v, 0)
    inner = v[1:end]
    entries = split_entries(inner)
    tgt = None
    for k, t in entries:
        if k == 'target':
            tgt = lit(value_of(t))
    if tgt not in TARGETS:
        return text
    ref = TARGETS[tgt]
    kept = []
    for k, t in entries:
        if k in ('host', 'sshPort', 'sshUser', 'sshCredential', 'platform') and k in ref:
            if lit(value_of(t)) == ref[k]:
                continue
        elif k == 'sshPort' and lit(value_of(t)) == '22':
            continue
        kept.append((k, t))
    new_inner = ''.join(t for k, t in kept)
    # 保留原有外层格式
    pre = text[:text.index('[')]
    post = v[end + 1:]
    return pre + '[' + new_inner + ']' + post


def shorten_cfg(body, stack):
    entries = split_entries(body)
    project = None
    for k, t in entries:
        if k == 'projectName':
            project = lit(value_of(t))
    kept = []
    for k, t in entries:
        v = lit(value_of(t)) if k else None
        drop = False
        if k == 'credentialsId' and v == 'github-token':
            drop = True
        elif k == 'registryCredential' and v == 'volcengine-registry':
            drop = True
        elif k == 'dingtalkCredential' and v == 'dingtalk-webhook':
            drop = True
        elif k == 'timeoutMinutes' and v == '40':
            drop = True
        elif k == 'deployTimeoutMinutes' and v == '45':
            drop = True
        elif k == 'testBranch' and v == 'test':
            drop = True
        elif k == 'prodBranch' and v == PROD_BRANCH[stack]:
            drop = True
        elif k == 'enableProd' and v == 'true':
            drop = True
        elif k == 'notify' and v == 'true':
            drop = True
        elif k in ('requireAiReview', 'requireAiReview'):
            drop = True
        elif k == 'imageRepo' and project and v == '%s/service/%s' % (CN, project):
            drop = True
        if drop:
            continue
        if k in ('test', 'prod', 'backup'):
            t = shorten_env_map(t, k)
        kept.append((k, t))
    out = ''.join(t for k, t in kept)
    out = re.sub(r'\n[ \t]*\n([ \t]*\n)+', '\n\n', out)
    return out


def process(script):
    m = re.search(r'\b(goCdPipeline|phpCdPipeline|pythonCdPipeline|nextjsCdPipeline)\(', script)
    if not m:
        return None
    fn = m.group(1)
    stack = STACK_OF[fn]
    open_i = m.end() - 1
    close_i = match_bracket(script, open_i)
    body = script[open_i + 1:close_i]
    new_body = shorten_cfg(body, stack)
    head = script[:m.start()]
    tail = script[close_i + 1:]
    # 去掉 properties([parameters(xxxParams(...))])
    head2 = re.sub(r'(?m)^properties\(\[parameters\(\w+Params\([^\n]*\)\)\]\)\s*\n\n?', '', head)
    head2 = head2.replace("jenkins-library@master", "jenkins-library@master")
    new_script = head2 + fn + '(' + new_body + ')' + tail
    old_map = '[' + body + ']'
    new_map = '[' + new_body + ']'
    # 等价校验脚本：保留 head 里的变量定义（如有），把两份 map 交给 cdEquiv
    equiv_head = re.sub(r'(?m)^properties\(\[parameters\(\w+Params\([^\n]*\)\)\]\)\s*\n', '', head)
    equiv_head = equiv_head.replace("@Library('jenkins-library@master')", "@Library('jenkins-library@feat/platform-unify')")
    equiv = equiv_head + 'def OLD_CFG = ' + old_map + '\n\ndef NEW_CFG = ' + new_map + '\n\ncdEquiv(\'%s\', OLD_CFG, NEW_CFG)\n' % stack
    return stack, new_script, equiv


def main(src, dst):
    os.makedirs(dst, exist_ok=True)
    os.makedirs(dst + '/equiv', exist_ok=True)
    for f in sorted(glob.glob(src + '/*.xml')):
        name = os.path.basename(f)[:-4]
        s = open(f, encoding='utf-8').read()
        m = re.search(r'<script>(.*?)</script>', s, re.S)
        if not m:
            continue
        sc = html.unescape(m.group(1))
        r = process(sc)
        if not r:
            continue
        stack, new_script, equiv = r
        open('%s/%s.groovy' % (dst, name), 'w', encoding='utf-8').write(new_script)
        open('%s/equiv/%s.groovy' % (dst, name), 'w', encoding='utf-8').write(equiv)
        print(name, stack, len(sc.splitlines()), '->', len(new_script.splitlines()))


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
