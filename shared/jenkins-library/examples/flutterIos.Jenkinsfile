// Flutter iOS 标准任务脚本样板（运行在 mac-arm64 节点；需先在对应文件夹录入凭据）。
@Library('jenkins-library@master') _

properties([parameters(flutterParams(testBranch: 'test', prodBranch: 'master'))])

flutterIosPipeline(
    projectName             : 'my-flutter-app',
    repo                    : 'https://github.com/Ad-Quanta/my-flutter-app.git',
    credentialsId           : 'github-token',
    testBranch              : 'test',
    prodBranch              : 'master',
    enableProd              : true,

    appIdentifier           : 'com.example.app',
    exportOptionsPlist      : 'ios/ExportOptions.plist',
    dartDefines             : ['ADS_ENABLED=false'],
    uploadTestTrack         : false,

    ascKeyId                : '<App Store Connect Key ID>',
    ascIssuerId             : '<App Store Connect Issuer ID>',
    ascApiKeyP8Cred         : 'app-my-app-asc-p8',
    distCertP12Cred         : 'app-my-app-ios-p12',
    distCertPassCred        : 'app-my-app-ios-p12-pass',
    provisioningProfileCred : 'app-my-app-ios-profile',

    dingtalkCredential      : 'dingtalk-webhook',
)
