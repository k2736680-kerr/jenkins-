# 远程只读/运维执行助手（PowerShell）
# 用法：  . D:\AutoTestTools\Projects\jenkins自动化\shared\scripts\remote.ps1
#         Invoke-On155 'docker ps'
#         Invoke-OnJenkins 'ls $JENKINS_HOME/jobs'
#         Invoke-On14 'docker ps -a'
#
# 前提：本机 ~/.ssh/config 有 Host jenkins-155（hadoop 密钥免密），见 shared/docs/访问凭据与登录方式.md
# 做法：脚本先转 base64，再在远端 `base64 -d | bash`，避开 PowerShell 吃引号和远端 zsh 的问题。
# 不含任何密码或私钥。

function ConvertTo-B64([string]$Text) {
    [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($Text -replace "`r", "")))
}

function Invoke-On155([string]$Script) {
    $b64 = ConvertTo-B64 $Script
    $o = & ssh -o BatchMode=yes jenkins-155 "echo $b64 | base64 -d | bash" 2>&1
    # ssh 登录横幅走 stderr，PowerShell 会当成 ErrorRecord，这里只留真正的输出
    $o | Where-Object { $_ -is [string] }
}

# 在 Jenkins 容器里执行（sh）。$JENKINS_HOME 在容器内可用。
function Invoke-OnJenkins([string]$Script) {
    $inner = ConvertTo-B64 $Script
    Invoke-On155 "echo $inner | base64 -d | docker exec -i jenkins sh"
}

# 在正式服 10.0.10.5 执行（经 Jenkins 容器里的 /tmp/prodkey 跳转）。已自动设置 rootless 的 DOCKER_HOST。
function Invoke-On14([string]$Script) {
    $pre = 'export XDG_RUNTIME_DIR=/run/user/$(id -u) DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock' + "`n"
    $inner = ConvertTo-B64 ($pre + $Script)
    Invoke-On155 ("echo $inner | base64 -d | docker exec -i jenkins ssh -i /tmp/prodkey " +
        "-o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=10 " +
        "deploy@10.0.10.5 bash -s 2>&1")
}
