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


st, body, _ = get(f'https://{REG}/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull',
                  auth=(USER, PASS))
token = json.loads(body).get('token') if st == 200 else None
if not token:
    print('token 失败', st, body[:150])
    sys.exit(1)

H = {'Authorization': f'Bearer {token}',
     'Accept': 'application/vnd.oci.image.manifest.v1+json,application/vnd.docker.distribution.manifest.v2+json'}

print('=' * 72)
print('火山仓库 php-runtime 的权威信息')
print('=' * 72)
st, body, h = get(f'https://{REG}/v2/service/php-runtime/manifests/8.2-fpm-arm64', headers=H)
if st == 200:
    m = json.loads(body)
    print(f"  manifest digest : {h.get('Docker-Content-Digest')}")
    print(f"  config digest   : {m['config']['digest']}   <== 这是镜像内容的唯一指纹")
    print(f"  layer 数量      : {len(m['layers'])}")
    total = sum(l['size'] for l in m['layers']) / 1024 / 1024
    print(f"  压缩后总大小     : {total:.1f} MB")
else:
    print('取失败', st, body[:150])
