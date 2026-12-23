// Flutter Android 标准任务。参数、状态、审批与其他栈一致。不要自己写 properties。
// 复制 projects 里现网脚本时，照 projects/flutter-ci/Jenkinsfile.stepfit-android。
@Library('jenkins-library@master') _

if (cdParamsGuard { properties([parameters(cdParams(stack: 'flutter', backup: false))]) }) { return }

flutterAndroidPipeline(
    projectName       : 'my-flutter-app',
    repo              : 'https://github.com/Ad-Quanta/my-flutter-app.git',
    autoMergePr       : true,
    packageName       : 'com.example.app',
    keystoreCred      : 'app-my-app-android-jks',
    storePassCred     : 'app-my-app-android-store-pass',
    keyPassCred       : 'app-my-app-android-key-pass',
    keyAlias          : 'upload',
    playServiceAccCred: 'app-my-app-play-json',
)
