import json, ssl, sys, urllib.request, base64

sys.stdout.reconfigure(encoding='utf-8')

REG = 'moyoung-ap-southeast-1.cr.volces.com'
USER = 'kerr@56313404'
PASS = 'Moyoung0808@'

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


def get(url, headers=None, auth=None):
    r = urllib.request.Request(url, headers=headers or {})
    if auth:
        tok = base64.b64encode(f'{auth[0]}:{auth[1]}'.encode()).decode()
        r.add_header('Authorization', f'Basic {tok}')
    try:
        with urllib.request.urlopen(r, timeout=25, context=ctx) as resp:
            return resp.status, resp.read(), dict(resp.headers)
    except urllib.error.HTTPError as e:
        return e.code, e.read(), dict(e.headers)
    except Exception as e:
        return None, str(e).encode(), {}


print('=' * 72)
print('火山仓库里 vega-server 有哪些 tag')
print('=' * 72)

st, body, _ = get(f'https://{REG}/service/token?service=harbor-registry&scope=repository:service/vega-server:pull',
                  auth=(USER, PASS))
token = json.loads(body).get('token') if st == 200 else None

if token:
    hdr = {'Authorization': f'Bearer {token}'}
    st, body, _ = get(f'https://{REG}/v2/service/vega-server/tags/list', headers=hdr)
    if st == 200:
        tags = json.loads(body).get('tags') or []
        print(f'  共 {len(tags)} 个 tag:')
        for t in sorted(tags)[:40]:
            print('   ', t)
        if len(tags) > 40:
            print(f'    ... 还有 {len(tags)-40} 个')
        if not tags:
            print('   (仓库里没有任何 vega-server 镜像)')
    else:
        print(f'  HTTP {st}: {body[:200]}')
else:
    print('token 失败')