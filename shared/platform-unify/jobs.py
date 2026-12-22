# -*- coding: utf-8 -*-
"""切换窗口用：备份 / 替换 / 回读比对 / 恢复 任务 config.xml（admin，需用户授权后才跑 apply / restore）。

用法：
  python3 jobs.py backup  <备份目录>             # 导出 gen 里涉及的全部任务 + 文件夹 config.xml
  python3 jobs.py plan                            # 只演练：取线上 config，替换脚本，写到 /tmp/cutover-plan，不 POST
  python3 jobs.py apply   <备份目录>              # 先确认备份在，再 POST，POST 后回读比对
  python3 jobs.py restore <备份目录>              # 用备份恢复
任务路径 ↔ 文件名：a_b_c.groovy ↔ a/job/b/job/c（和 scratch/live-config 命名一致）。
"""
import glob, html, os, re, subprocess, sys, tempfile, urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
GEN = os.path.join(HERE, '..', 'gen')
JX = os.environ.get('JX', '/tmp/jx.sh')
PLAN = '/tmp/cutover-plan'

FOLDERS = ['ad-products', 'ai-products', 'app-products', 'biz-products', 'middleware',
           'app-products/auro-talk', 'app-products/stepfit', 'biz-products/sirius', 'biz-products/spica', 'biz-products/vega']


def jx(method, path, *args):
    r = subprocess.run(['bash', JX, method, path, *args], capture_output=True)
    return r.stdout


def job_path(name):
    parts = name.split('_')
    # 约定：文件夹名里没有下划线；任务名里有连字符不是下划线
    return '/' + '/'.join('job/' + p for p in parts)


def gen_files():
    out = {}
    for sub in ('out', 'frontend', 'middleware'):
        for f in glob.glob(os.path.join(GEN, sub, '*.groovy')):
            out[os.path.basename(f)[:-len('.groovy')]] = f
    return out


def split_script(xml):
    m = re.search(r'(<definition class="org\.jenkinsci\.plugins\.workflow\.cps\.CpsFlowDefinition"[^>]*>\s*<script>)(.*?)(</script>)', xml, re.S)
    return m


def cmd_backup(d):
    os.makedirs(d, exist_ok=True)
    n = 0
    for name in gen_files():
        x = jx('GET', job_path(name) + '/config.xml')
        assert x.startswith(b'<?xml'), name
        open(os.path.join(d, name + '.xml'), 'wb').write(x)
        n += 1
    for fo in FOLDERS:
        p = '/' + '/'.join('job/' + s for s in fo.split('/'))
        x = jx('GET', p + '/config.xml')
        if x.startswith(b'<?xml'):
            open(os.path.join(d, 'FOLDER_' + fo.replace('/', '_') + '.xml'), 'wb').write(x)
            n += 1
    print('backup files:', n, '->', d)


def build_new(name, path):
    cur = jx('GET', job_path(name) + '/config.xml').decode('utf-8')
    m = split_script(cur)
    if not m:
        raise SystemExit('no inline script: ' + name)
    new_script = open(path, encoding='utf-8').read()
    return cur, cur[:m.start(2)] + html.escape(new_script, quote=False) + cur[m.end(2):]


def cmd_plan():
    os.makedirs(PLAN, exist_ok=True)
    bad = 0
    for name, path in sorted(gen_files().items()):
        try:
            cur, new = build_new(name, path)
        except SystemExit as e:
            print('SKIP', e)
            bad += 1
            continue
        import xml.dom.minidom as md
        md.parseString(new.encode('utf-8'))
        open(os.path.join(PLAN, name + '.xml'), 'w', encoding='utf-8').write(new)
        print('plan ok', name, len(cur), '->', len(new))
    print('bad:', bad)


def cmd_apply(d):
    for name, path in sorted(gen_files().items()):
        bk = os.path.join(d, name + '.xml')
        assert os.path.isfile(bk), 'missing backup ' + name
    fail = 0
    for name, path in sorted(gen_files().items()):
        cur, new = build_new(name, path)
        tmp = tempfile.NamedTemporaryFile('wb', delete=False, suffix='.xml')
        tmp.write(new.encode('utf-8')); tmp.close()
        code = jx('POST', job_path(name) + '/config.xml', '-H', 'Content-Type: application/xml; charset=UTF-8',
                  '--data-binary', '@' + tmp.name, '-o', '/dev/null', '-w', '%{http_code}').decode()
        back = jx('GET', job_path(name) + '/config.xml').decode('utf-8')
        mb = split_script(back)
        same = bool(mb) and html.unescape(mb.group(2)) == open(path, encoding='utf-8').read()
        print(('OK  ' if code == '200' and same else 'FAIL'), name, code, 'readback-equal' if same else 'readback-DIFF')
        fail += 0 if code == '200' and same else 1
    print('failed:', fail)
    sys.exit(1 if fail else 0)


def cmd_restore(d):
    fail = 0
    for f in sorted(glob.glob(os.path.join(d, '*.xml'))):
        base = os.path.basename(f)[:-4]
        if base.startswith('FOLDER_'):
            fo = base[len('FOLDER_'):]
            # 文件夹名可能含连字符，不含下划线；子文件夹路径里的 / 被换成 _
            p = '/' + '/'.join('job/' + s for s in fo.split('_'))
        else:
            p = job_path(base)
        code = jx('POST', p + '/config.xml', '-H', 'Content-Type: application/xml; charset=UTF-8',
                  '--data-binary', '@' + f, '-o', '/dev/null', '-w', '%{http_code}').decode()
        print(('OK  ' if code == '200' else 'FAIL'), base, code)
        fail += 0 if code == '200' else 1
    print('failed:', fail)
    sys.exit(1 if fail else 0)


def classify(path):
    t = open(path, encoding='utf-8').read()
    if re.search(r'\b(go|php|python|nextjs)CdPipeline\(|frontendCdPipeline\(|composeStackPipeline\(', t):
        return 'cd'
    if 'cdParamsGuard' in t:
        return 'guard-only'
    return 'skip'   # Flutter / seaweedfs / wedata-ci：没有 DRY_RUN，不触发


def wait_build(job, n, tries=60):
    import json, time
    for _ in range(tries):
        time.sleep(5)
        try:
            j = json.loads(jx('GET', f'{job}/{n}/api/json?tree=building,result,description'))
            if not j['building']:
                return j
        except Exception:
            pass
    return {'result': 'TIMEOUT', 'description': ''}


def cmd_refresh(filters):
    import json
    bad = 0
    for name, path in sorted(gen_files().items()):
        if filters and not any(f in name for f in filters):
            continue
        kind = classify(path)
        if kind == 'skip':
            print('SKIP (无 DRY_RUN)', name)
            continue
        job = job_path(name)
        n1 = json.loads(jx('GET', job + '/api/json?tree=nextBuildNumber'))['nextBuildNumber']
        jx('POST', job + '/buildWithParameters?DRY_RUN=true&ENV=test', '-o', '/dev/null')
        r1 = wait_build(job, n1, 24)
        # 第一次：期望 NOT_BUILT（只刷新参数页）；若已经是新参数页则这一次就是演练，结果应是 SUCCESS 且描述含「演练」
        ok1 = r1.get('result') == 'NOT_BUILT' or (r1.get('result') == 'SUCCESS' and '演练' in (r1.get('description') or ''))
        if not ok1:
            print('STOP  第一次触发结果异常，停止后续任务：', name, r1)
            sys.exit(2)
        if kind == 'guard-only':
            print('OK    (仅刷新参数页)', name, r1.get('result'))
            continue
        if r1.get('result') == 'NOT_BUILT':
            n2 = json.loads(jx('GET', job + '/api/json?tree=nextBuildNumber'))['nextBuildNumber']
            jx('POST', job + '/buildWithParameters?DRY_RUN=true&ENV=test', '-o', '/dev/null')
            r2 = wait_build(job, n2, 60)
        else:
            r2 = r1
        good = r2.get('result') == 'SUCCESS' and '演练' in (r2.get('description') or '')
        print('OK   ' if good else 'FAIL ', name, r2.get('result'), r2.get('description'))
        bad += 0 if good else 1
    print('failed:', bad)
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    c = sys.argv[1]
    if c == 'backup':
        cmd_backup(sys.argv[2])
    elif c == 'plan':
        cmd_plan()
    elif c == 'apply':
        cmd_apply(sys.argv[2])
    elif c == 'restore':
        cmd_restore(sys.argv[2])
    elif c == 'refresh':
        cmd_refresh(sys.argv[2:])
    else:
        raise SystemExit(__doc__)
