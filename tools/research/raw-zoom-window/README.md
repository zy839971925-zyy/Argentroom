# 传感器裁切 RAW：同帧读窗实验，不是已经适配的相机模式

本目录不参与 APK 构建，不开启镜头，不写 DNG。只回答一个问题：**若某次 RAW 的实际物理读窗、其中有效像素网格以及同一坐标域的目标构图已经核实，显影还要裁哪里？** 硬件、配色、清晰度实拍均未据此认证。

假设普通全幅 4000×3000 RAW，中心 2×只剩 2000×1500（3 MP）。若此镜头能给完整 8000×6000 RAW，保留全底后在显影前取中心 4000×3000（12 MP）。另一种可选情况是 ISP 在充足光照下直接输出同样 4000×3000 的窄视场 RAW：**不可再裁 2×**，也无法从这张 RAW 恢复全视场。返回普通模式不得暗中改用 JPEG、换镜头或再曝光。

## 输入、坐标与验证

- 能力条件：API 34+；本镜头公开 RAW、该 RAW 流的 CROPPED_RAW use case、可实际配置的流组合。声明支持不代表去合并像素、提升了多少细节或任意倍率都生效。
- 只接受本次选择、绑定且核实的物理源。物理 CaptureResult 的帧号须与父结果相符，Image 的格式/尺寸/时间戳须与同次结果一致。真实接入还须验证飞行中的快门 token、session generation、physical result 归属、RAW 传输/几何、CFA 与生成文件；本原型输入是这些验证之后的事实，不替代校验。
- 取同次结果的 SCALER_RAW_CROP_REGION，不按请求倍率、预览缩略图或等效焦距反推。摄像头可返回偏心或比预期更宽的窗口。先将读窗和目标换算到**同一枚未旋转物理传感器、同一个 pre-correction 坐标域**。不要直接把经过畸变矫正的 JPEG / 逻辑镜头取景坐标传入。能确认是 pre-local 坐标时，统一以 (0,0) 为起点，或对读窗和目标一起加上静态偏移一次。
- 已验证的像素映射还须给出：文件实际存储网格、其中对应这次传感器读窗的有效样本范围（排除光学黑边）。不能只靠 Image.width、Exif 数字变焦或默认 TIFF ActiveArea 来证明这个映射。存在非线性变形、未核实像素模式、坐标域不一致或目标超出实际视场时明确拒绝；不靠拉伸补缺边。
- 在有效网格内将左右、上下边界分别按实际读窗线性映射，左/上向下取整，右/下向上取整。应在合适的显影/去马赛克坐标域使用这个 ROI；直接裁 Bayer 字节会引入 CFA 相位、黑电平、镜头阴影、旋转等额外问题。EXIF 方向发生在坐标换算之后。与“再裁一次请求倍率”不同，若请求构图等于实际读窗，输出就是全部有效像素。
- 真机接受标准：普通全幅 / 全像素后裁 / 明确自选传感器裁切模式分别拍摄，保持镜头、焦点、曝光可比；检查独立打开的 DNG 及相册 JPEG、有效像素数、实际视角、边缘定位/细节、低光噪声、颜色和方向。验证失败不伪造完整视场或超采；原生全像素模式优先于不可逆裁切。正常发布路径目前不向 HAL 申请 CROPPED_RAW。

运行 `python3 -m unittest discover -s tools/research/raw-zoom-window -v`。覆盖同倍率不重裁、不同轴比例、偏心、带光学黑边、非零 pre 起点、不可恢复视场/缺失证据，及旋转之后像素仍与独立标记图相符。6006 个窗口穷举只是在一个可完整检验的小坐标域，不是所有传感器实测。

来源：[CameraMetadata.CROPPED_RAW](https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#SCALER_AVAILABLE_STREAM_USE_CASES_CROPPED_RAW)、[同帧实际 RAW_CROP_REGION](https://developer.android.com/reference/android/hardware/camera2/CaptureResult#SCALER_RAW_CROP_REGION)、[Android 多相机 API](https://developer.android.com/media/camera/camera2/multi-camera)、[AOSP DngCreator 原生写入](https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/jni/android_hardware_camera2_DngCreator.cpp)。
