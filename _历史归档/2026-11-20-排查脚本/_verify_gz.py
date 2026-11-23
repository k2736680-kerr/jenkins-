import base64
import json
import ssl
import sys
import urllib.error
import urllib.request

sys.stdout.reconfigure(encoding='utf-8')

USER = 'kerr@56313404'
PASS = 'Moyoung0808@'

REPOS = [
    ('广州（新建）', 'moyoung-cn-guangzhou.cr.volces.com'),
    ('新加坡（旧）', 'moyoung-ap-southeast-1.cr.volces.com'),
]

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


def get(url, headers=None, auth=None, timeout=25):
    r = urllib.request.Request(url, headers=headers or {})
    if auth:
        tok = base64.b64encode(f'{auth[0]}:{auth[1]}'.encode()).decode()
        r.add_header('Authorization', f'Basic {tok}')
    try:
        with urllib.request.urlopen(r, timeout=timeout, context=ctx) as resp:
            return resp.status, resp.read(), dict(resp.headers)
    except urllib.error.HTTPError as e:
        return e.code, e.read(), dict(e.headers)
    except Exception as e:
        return None, str(e).encode(), {}


for name, reg in REPOS:
    print('=' * 68)
    print(f'{name}   {reg}')
    print('=' * 68)

    st, body, _ = get(f'https://{reg}/v2/', timeout=15)
    print(f'  连通性: status={st}')

    st, body, _ = get(
        f'https://{reg}/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull',
        auth=(USER, PASS), timeout=20)
    if st != 200:
        print(f'  token 失败: {st} {body[:150]}')
        print()
        continue
    token = json.loads(body).get('token')
    print(f'  token: OK (len={len(token)})')

    H = {'Authorization': f'Bearer {token}',
         'Accept': 'application/vnd.oci.image.manifest.v1+json,application/vnd.docker.distribution.manifest.v2+json'}

    st, body, h = get(f'https://{reg}/v2/service/php-runtime/manifests/8.2-fpm-arm64', headers=H)
    if st != 200:
        print(f'  manifest 失败: {st} {body[:150]}')
        print()
        continue

    man = json.loads(body)
    print(f'  manifest digest : {h.get("Docker-Content-Digest")}')
    print(f'  config  digest : {man["config"]["digest"]}')
    print(f'  layer 数       : {len(man["layers"])}')
    total = sum(l['size'] for l in man['layers'])
    print(f'  压缩总大小      : {total/1024/1024:.1f} MB')
    print()
