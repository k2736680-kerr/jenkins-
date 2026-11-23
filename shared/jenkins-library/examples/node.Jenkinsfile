// Node 项目调用。用 pnpm 或 yarn 时改 testCmd。

@Library('jenkins-library@master') _

nodePipeline(
    repo: 'https://github.com/Ad-Quanta/你的仓库.git',
    branch: 'test',
    credentialsId: 'github-token',
    image: 'node:24',
    testCmd: 'if [ -f package-lock.json ]; then npm ci; else npm install; fi && npm test'
)
