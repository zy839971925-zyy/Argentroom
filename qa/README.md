# Android QA · 测试与产品分开

**只构建 APK？** 正常构建即可；不需要初始化此目录下的回归套件。`qa/android` 是同一仓库的 **Git 子模块固定提交**，而不是第三方依赖、浮动分支或第二份应用。产品的普通编译既不检查它，也不下载它。

**跑完整 Android JVM/Robolectric 回归：**

```sh
python3 tools/qa/android_suite.py init
./gradlew :app:testDebugUnitTest
python3 tools/qa/android_suite.py report --full app/build/test-results/testDebugUnitTest
```

Windows 使用 `python` 与 `gradlew.bat`。断网前先初始化；已经匹配的干净 checkout 不访问网络。源码 ZIP 不包含 Git 对象，请使用 Git checkout 运行完整套件。CI 也按 gitlink 初始化；提交、文件不一致或未取回时必须失败，不允许“零测试通过”。

完整 CI 对照固定 QA 源码与 Gradle 真实结果：每个含 JUnit 用例的顶层类都须出现在结果中；单独标记仅因外部夹具缺少而跳过的项目，快门、真实裁切、保存等固定核心用例必须实跑通过，不能用单个合规测试或过滤后的报告冒充全套。专项测试仍可用不带 `--full` 的报告。不会为生成报告重跑一次测试。

**改测试：** 在 `quality/android-regression-suite` 的工作分支提交被测行为、用例和夹具改动；把对应提交推到仓库，再在产品分支 `git add qa/android` 更新锁定。不要把运行记录、手机照片或 APK 放入 QA。只有升级 pin，产品才会采用新测试；验证永远不用该分支的浮动 HEAD。

**保留的门禁：** `app/src/test` 里唯一留下的法律声明一致性测试同时是离线 LibRaw 合规材料；`app/src/androidTest` 验证同一个真实 APK，截图参考和 CTest/原生数值等价检查也保留。子模块不是替代这些验证的捷径。

## Portable checks / 桌面校验

同一个固定 QA 提交还保存成像、上游数据、发布契约和 Python 工具的回归用例；产品的 `tools/<domain>` 只保留可运行的工具。运行全套离线发布检查前先初始化：`python3 tools/qa/android_suite.py init`，然后 `bash tools/ci/source_checks.sh`。只检查特定功能，例如：

```sh
python3 tools/qa/portable_suite.py --init --pattern test_profile_catalog.py upstream
python3 tools/qa/portable_suite.py quality  # needs the NumPy, Pillow, colour-science==0.4.7 (see docs/FILM_LAB.md)
```

每组隔离导入并实报收集/执行数。模块缺失、未匹配、权限失败或全跳过都不算通过。普通 APK 构建不触碰 QA。Native CTest、正式 APK 的 R8/签名/合规检查仍在源码树，不能用宿主模拟断言取代。

**专项复现（非日常构建）：** 初始化固定套件后，`qa/android/proofs/` 按 Android、Apple、影像夹具和网站分类保存可选工具；不保存用户照片和二进制结果。正式设备与模拟器检查入口留在 [tools/android](../tools/android)，JNI/发布校验留在 [tools/ci](../tools/ci)。
