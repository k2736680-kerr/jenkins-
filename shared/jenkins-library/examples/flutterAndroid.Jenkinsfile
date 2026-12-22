// Flutter Android 标准任务脚本样板（贴进 Jenkins 任务配置即可；需先在对应文件夹录入凭据）。
@Library('jenkins-library@master') _

properties([parameters(flutterParams(testBranch: 'test', prodBranch: 'master'))])

flutterAndroidPipeline(
    projectName        : 'my-flutter-app',
    repo               : 'https://github.com/Ad-Quanta/my-flutter-app.git',
    credentialsId      : 'github-token',
    testBranch         : 'test',
    prodBranch         : 'master',
    enableProd         : true,

    packageName        : 'com.example.app',
    dartDefines        : ['ADS_ENABLED=true'],
    buildApk           : false,

    // 推荐按 app-products/<app>/ 文件夹隔离凭据
    keystoreCred       : 'app-my-app-android-jks',
    storePassCred      : 'app-my-app-android-store-pass',
    keyPassCred        : 'app-my-app-android-key-pass',
    keyAlias           : 'upload',
    playServiceAccCred : 'app-my-app-play-json',

    dingtalkCredential : 'dingtalk-webhook',
)
