// sirius-proxy 接入模板（第一阶段：只验证，不部署）。
// 放在业务仓根目录命名为 Jenkinsfile，或直接粘进 Jenkins 任务的 Pipeline 脚本框。
//
// 前置条件（缺一不可）：
// 1. 凭据 git-zenglinx 的公钥已加成 sirius-proxy 仓库的部署密钥；
//    未完成前把 credentialsId 临时改成 'gnillor-test' 才能检出。
// 2. 仓库 Makefile 没有 test 目标，所以 testCmd 必须显式写 go test ./...，不能用默认 make test-ci。
//
// 部署阶段暂不接：仓库没有 Dockerfile，且 155 上还没有 sirius-proxy 的 stack。
// 等 Dockerfile 和部署脚本就绪后，再把 goCdPipeline 的三步发布补上（需先建 test 分支）。

pipeline {
    agent { label 'worker-02' }
    options {
        timestamps()
        disableConcurrentBuilds()
        buildDiscarder(logRotator(numToKeepStr: '20'))
        timeout(time: 30, unit: 'MINUTES')
    }
    parameters {
        string(name: 'BRANCH', defaultValue: 'main', trim: true, description: '要构建的分支')
        booleanParam(name: 'RUN_TEST', defaultValue: true, description: '是否执行 go test')
    }
    environment {
        GOPROXY = 'https://goproxy.cn,direct'
        GOFLAGS = '-mod=mod'
    }
    stages {
        stage('Checkout') {
            steps {
                checkout([
                    $class: 'GitSCM',
                    branches: [[name: "*/${params.BRANCH}"]],
                    userRemoteConfigs: [[
                        url          : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/sirius-proxy.git',
                        credentialsId: 'git-zenglinx'
                    ]]
                ])
                script {
                    env.GIT_SHA = sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()
                    env.GIT_SUBJECT = sh(script: 'git log -1 --format=%s', returnStdout: true).trim()
                    currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.GIT_SHA}"
                    currentBuild.description = "${params.BRANCH}｜${env.GIT_SUBJECT.take(40)}"
                }
            }
        }
        stage('Build') {
            steps {
                // 官方 golang 镜像；--network host 是为了走 155 的 mihomo 代理拉依赖
                sh '''
                    set -euo pipefail
                    docker run --rm --network host \
                      -v "$PWD:/src" -w /src \
                      -e GOPROXY="$GOPROXY" \
                      -e HTTP_PROXY="$HTTP_PROXY" -e HTTPS_PROXY="$HTTPS_PROXY" -e NO_PROXY="$NO_PROXY" \
                      golang:1.23 \
                      sh -c 'go build -o bin/sirius-proxy main.go && ls -l bin/sirius-proxy'
                '''
            }
        }
        stage('Test') {
            when { expression { params.RUN_TEST } }
            steps {
                // 测试全部用 httptest，不连数据库，可以直接跑
                sh '''
                    set -euo pipefail
                    docker run --rm --network host \
                      -v "$PWD:/src" -w /src \
                      -e GOPROXY="$GOPROXY" \
                      -e HTTP_PROXY="$HTTP_PROXY" -e HTTPS_PROXY="$HTTPS_PROXY" -e NO_PROXY="$NO_PROXY" \
                      golang:1.23 \
                      sh -c 'go test -v ./...'
                '''
            }
        }
        stage('Vet') {
            steps {
                sh '''
                    set -euo pipefail
                    docker run --rm --network host \
                      -v "$PWD:/src" -w /src \
                      -e GOPROXY="$GOPROXY" \
                      -e HTTP_PROXY="$HTTP_PROXY" -e HTTPS_PROXY="$HTTPS_PROXY" -e NO_PROXY="$NO_PROXY" \
                      golang:1.23 \
                      sh -c 'go vet ./...'
                '''
            }
        }
    }
    post {
        success {
            echo "sirius-proxy ${env.GIT_SHA} 验证通过（未部署）"
        }
        failure {
            echo "sirius-proxy ${env.GIT_SHA} 验证失败"
        }
    }
}
