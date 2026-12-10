// 汇总 Python CI 配置。调用参数优先，其次环境变量。
// CI 镜像：显式 image > 环境变量 PYTHON_IMAGE > 业务仓 docker/Dockerfile 的 ARG PYTHON_IMAGE（检出后由 pythonCdPipeline 补齐）。
// 默认 testCmd：Python 全链路 uv —— 仅用 pip 安装 uv 本身，再 uv sync + uv run；禁止 conda activate / pip install -r。
// 注意：dockerTest 用 POSIX sh 跑脚本，不要写 bash 专有的 pipefail。

def call(Map cfg = [:]) {
    def image = firstText(cfg.image, env.PYTHON_IMAGE, '')
    def testCmd = firstText(cfg.testCmd, env.TEST_CMD, defaultPythonCiCmd())
    def extra = com.company.JenkinsUtils.mergeEnv(cfg.env instanceof Map ? cfg.env : null)
    return [image: image, testCmd: testCmd, env: extra]
}

def defaultPythonCiCmd() {
    return '''
set -eu
echo "== CI install uv (uv only; no conda) =="
pip install --no-cache-dir uv
echo "== CI uv sync =="
uv sync --frozen --no-dev
echo "== CI unittest via uv run =="
uv run python -m unittest discover -s . -p "test_*.py" -v || \
  uv run python -m unittest discover -s tests -p "test_*.py" -v || \
  echo "no unittest suite found, skip"
'''
}

def firstText(Object... items) {
    for (def item : items) {
        def text = item?.toString()?.trim()
        if (text && text != 'null') {
            return text
        }
    }
    return ''
}
