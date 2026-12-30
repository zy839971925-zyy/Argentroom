# Android QA · 测试与产品分开

**只构建 APK？** 正常构建即可；不需要初始化此目录下的回归套件。`qa/android` 是同一仓库的 **Git 子模块固定提交**，而不是第三方依赖、浮动分支或第二份应用。产品的普通编译既不检查它，也不下载它。

**跑完整 Android JVM/Robolectric 回归：**

```sh
python3 tools/qa/android_suite.py init
./gradlew :app:testDebugUnitTest
```

Windows 使用 `python` 与 `gradlew.bat`。断网前先初始化；已经匹配的干净 checkout 不访问网络。源码 ZIP 不包含 Git 对象，请使用 Git checkout 运行完整套件。CI 也按 gitlink 初始化；提交、文件不一致或未取回时必须失败，不允许“零测试通过”。

**改测试：** 在 `quality/android-regression-suite` 的工作分支提交被测行为、用例和夹具改动；把对应提交推到仓库，再在产品分支 `git add qa/android` 更新锁定。不要把运行记录、手机照片或 APK 放入 QA。只有升级 pin，产品才会采用新测试；验证永远不用该分支的浮动 HEAD。

**保留的门禁：** `app/src/test` 里唯一留下的法律声明一致性测试同时是离线 LibRaw 合规材料；`app/src/androidTest` 验证同一个真实 APK，截图参考和 CTest/原生数值等价检查也保留。子模块不是替代这些验证的捷径。
