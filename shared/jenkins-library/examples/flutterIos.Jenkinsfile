// Flutter iOS 标准任务，运行在 mac-arm64。参数、状态、审批与其他栈一致。不要自己写 properties。
// 复制时照 projects/flutter-ci/Jenkinsfile.stepfit-ios。
@Library('jenkins-library@master') _

if (cdParamsGuard { properties([parameters(cdParams(stack: 'flutter', backup: false))]) }) { return }

flutterIosPipeline(
    projectName            : 'my-flutter-app',
    repo                   : 'https://github.com/Ad-Quanta/my-flutter-app.git',
    autoMergePr            : true,
    appIdentifier          : 'com.example.app',
    uploadTestTrack        : true,
    ascKeyId               : '<App Store Connect Key ID>',
    ascIssuerId            : '<App Store Connect Issuer ID>',
    ascApiKeyP8Cred        : 'app-my-app-asc-p8',
    distCertP12Cred        : 'app-my-app-ios-p12',
    distCertPassCred       : 'app-my-app-ios-p12-pass',
    provisioningProfileCred: 'app-my-app-ios-profile',
)
