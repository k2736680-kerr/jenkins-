# -*- coding: utf-8 -*-
"""目录显示名 + 构建保留策略（只改显示名称和保留数，name / URL 不变）。需要 admin（经用户授权后运行）。

用法：
  python3 display-and-keep.py plan        # 只显示要改什么
  python3 display-and-keep.py apply       # 备份到 /tmp/display-keep-backup/ 后 POST，并回读核对
"""
import html, os, re, subprocess, sys

JX = os.environ.get('JX', '/tmp/jx.sh')
BK = '/tmp/display-keep-backup'

FOLDER_NAMES = {
    'ad-products': '广告业务', 'ai-products': 'AI 业务', 'app-products': '移动应用',
    'biz-products': '业务服务', 'middleware': '基础设施',
    'app-products/auro-talk': 'Auro Talk', 'app-products/stepfit': 'StepFit',
    'app-products/mediation-sdk': 'Mediation SDK',
    'biz-products/sirius': 'Sirius', 'biz-products/spica': 'Spica', 'biz-products/vega': 'Vega',
}
JOB_NAMES = {
    'app-products/auro-talk/auro-talk-android': 'Android', 'app-products/auro-talk/auro-talk-ios': 'iOS',
    'app-products/stepfit/stepfit-android': 'Android', 'app-products/stepfit/stepfit-ios': 'iOS',
    'app-products/mediation-sdk/mediation-sdk-android': 'Android', 'app-products/mediation-sdk/mediation-sdk-ios': 'iOS',
}
# 流水线 options 里没有 buildDiscarder、或不是 20 的任务，在任务配置里补 20
KEEP20 = ['app-products/flutter-ci', 'app-products/mediation-sdk/mediation-sdk-android', 'app-products/mediation-sdk/mediation-sdk-ios',
          'middleware/dagster', 'middleware/wedata-ci', 'middleware/seaweedfs']


def jx(method, path, *a):
    return subprocess.run(['bash', JX, method, path, *a], capture_output=True).stdout


def p(path):
    return '/' + '/'.join('job/' + s for s in path.split('/'))


def set_display(xml, name):
    esc = html.escape(name, quote=False)
    if re.search(r'<displayName>.*?</displayName>|<displayName/>', xml, re.S):
        return re.sub(r'<displayName>.*?</displayName>|<displayName/>', f'<displayName>{esc}</displayName>', xml, count=1, flags=re.S)
    # 插在 description 后面（顶层）
    # 只在顶层（2 空格缩进）找锚点，避免插进文件夹凭据等嵌套元素里
    m = re.search(r'\n  <description>.*?</description>|\n  <description/>', xml, re.S)
    if m:
        return xml[:m.end()] + f'\n  <displayName>{esc}</displayName>' + xml[m.end():]
    m = re.search(r'\n  <properties', xml)
    assert m, 'no anchor for displayName'
    return xml[:m.start()] + f'\n  <displayName>{esc}</displayName>' + xml[m.start():]


def set_keep(xml, n=20):
    strat = ('<jenkins.model.BuildDiscarderProperty>\n      <strategy class="hudson.tasks.LogRotator">\n'
             f'        <daysToKeep>-1</daysToKeep>\n        <numToKeep>{n}</numToKeep>\n'
             '        <artifactDaysToKeep>-1</artifactDaysToKeep>\n        <artifactNumToKeep>-1</artifactNumToKeep>\n'
             '      </strategy>\n    </jenkins.model.BuildDiscarderProperty>')
    if '<jenkins.model.BuildDiscarderProperty>' in xml:
        return re.sub(r'<numToKeep>-?\d+</numToKeep>', f'<numToKeep>{n}</numToKeep>', xml, count=1)
    if '<properties/>' in xml:
        return xml.replace('<properties/>', '<properties>\n    ' + strat + '\n  </properties>', 1)
    return xml.replace('<properties>', '<properties>\n    ' + strat, 1)


def targets():
    t = {}
    for k, v in FOLDER_NAMES.items():
        t.setdefault(k, {})['display'] = v
    for k, v in JOB_NAMES.items():
        t.setdefault(k, {})['display'] = v
    for k in KEEP20:
        t.setdefault(k, {})['keep'] = 20
    return t


def main(mode):
    os.makedirs(BK, exist_ok=True)
    bad = 0
    for path, ch in sorted(targets().items()):
        cur = jx('GET', p(path) + '/config.xml').decode('utf-8')
        if not cur.startswith('<?xml'):
            print('SKIP (取不到)', path); bad += 1; continue
        new = cur
        if 'display' in ch:
            new = set_display(new, ch['display'])
        if 'keep' in ch:
            new = set_keep(new, ch['keep'])
        what = ' '.join(f'{k}={v}' for k, v in ch.items())
        if new == cur:
            print('same', path, what); continue
        if mode == 'plan':
            print('plan', path, what); continue
        open(os.path.join(BK, path.replace('/', '_') + '.xml'), 'w', encoding='utf-8').write(cur)
        tmp = '/tmp/dk.xml'; open(tmp, 'w', encoding='utf-8').write(new)
        code = jx('POST', p(path) + '/config.xml', '-H', 'Content-Type: application/xml; charset=UTF-8',
                  '--data-binary', '@' + tmp, '-o', '/dev/null', '-w', '%{http_code}').decode()
        back = jx('GET', p(path) + '/config.xml').decode('utf-8')
        ok = code == '200'
        if 'display' in ch:
            ok = ok and f"<displayName>{html.escape(ch['display'], quote=False)}</displayName>" in back
        if 'keep' in ch:
            ok = ok and f"<numToKeep>{ch['keep']}</numToKeep>" in back
        print('OK  ' if ok else 'FAIL', path, what, code)
        bad += 0 if ok else 1
    print('failed:', bad)
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'plan')
