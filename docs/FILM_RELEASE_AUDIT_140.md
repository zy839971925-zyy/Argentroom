# 胶片与 800T 审计 · Film review 1.3.10

**本轮没有改变胶片模型或默认色调。** 我们复查了 125 款胶片（103 彩色、22 黑白）、13 种印纸/印片的目录和来源，以及 774 条胶片默认输出的配方路径。绿色趋黄并不出现在所有胶片或照明中。既没有可对齐的实拍胶片和扫描基准，也没有证据证明全局扳动色相会更准。历史 LC Standard 也保持原色彩流程，没把它重新做成一款 100F 预设。

## 全胶片复查

[每款胶片的实测行](data/film-release-audit.csv)把默认印片或直扫、来源和依据等级，与本轮的原生引擎结果放在一起。来源与 138 项光谱资产哈希参见[目录台账](../tools/lab/catalogue.csv)及[上游对照](UPSTREAM_PARITY.md)。等级并不代表模型经过实物标定。800T 是基于 500T 的衍生模型，效果还依赖所选印片；不能从相似的厂牌或缺失独立测量的数据推断另一条参数曲线是真的。

| 条件 | Linux CPU 读数 |
|---|---:|
| 125 款 × Fast/Exact，三个楔形亮度位置，最大绝对 Y 差 | 0.000412955（Pro Image 100） |
| 774 条路径，最大 ΔE00，Fast 对 Exact | 0.048520（Vision2 250D） |
| 同一组路径，同尺寸 Native Preview 对 Fast | 0.091647（Velvia 100） |

这些是固定输入、固定印片或直扫、禁用空间效果的**路线一致性**检查，不是实物精度、手机显示或全尺寸导出的误差上界。彩色测试覆盖 D65、A、LED-B3，包含普通输入和对钨丝光型额外的历史琥珀滤镜对照。黑白样本不计算色相。曝光、RAW/JPEG 白平衡、不同印片、色域触边会改变“绿色”的呈现；对比两个设置时用同一张照片、相同白平衡和印片。Classic 在 1,957 个绿色样本中有 546 个输出触边；换 Balanced 或 Studio 可能保住细节，不一定纠正特定胶片色相。详情见[照明和成像解释](FILM_LAB_VALIDATION.md#same-stimulus-not-the-same-number-of-visible-greens)。

**旧 LC Standard。** 这是独立的社区后处理（编码 sRGB），不是物理胶片，也不是徕卡官方相机色彩空间。将历史实现的矩阵、曲线与当前 Android/Skia 位图路径在 197,376 个通道值上对照，只有 3 个相差 1/255。保留已存配方以及既有格式限制，不把该结果当作相机色彩真实性的证据。白底参数相纸不含 LC 色彩变换。

## 800T：高光重构与白晕

简洁模式「质感」、胶片工序「光晕」和主编辑工具「光晕」共享同一连续 **0–8 EV** 参数。可拖动刻度（刻线并非档位）、点击数字输入或用无障碍调节。0 / 1 / 4 EV 仍是方便对照的快捷键，**默认仍为 4 EV**。已存的 0 EV、自定义值和旧配方迁移规则不变。0 EV 关闭额外的高光重构，不等于关闭整个光晕。拍白天反光物时，若看到不自然的浅色外沿，可从 1 EV 往上微调；夜景不必沿用同一数值。

测试将灯面、边界外第一像素、同一表面远离光源的像素分开，对 0、1、3.1311、3.1379、4、8 EV 运行 Fast / Exact / Native Preview。三个路线都区分相距 0.0068 EV 的输出。在合成白天边界上，光源以外第一像素从 1 EV 的约 **206 / 179 / 166** 变为 4 EV 的 **255 / 245 / 221**，但发光体中心变化小于一个 8 位色码。应区分外圈受邻域重构和后续底片/扫描肩部影响的近白泛光，与真实发光体中心的白、以及另一个锐化造成的暗边问题。这个实验**没有**重现外圈全部达到 #FFFFFF。

试验性的邻域曝光上限在个别合成边缘有分离红晕的效果，但全尺寸对照否决了替换默认：
- Oia 5856 × 3909 日景：Fast 有 301,188 / 22,891,104 像素的任一 RGB 通道变动至少 10/255，Exact 为 301,548。两者都没出现纯白像素，不能把这些差值算作“修好白晕”。
- 香港 2714 × 2549 夜景：Fast 仍有 726 个像素达到该阈值；4096 × 512 大宽图的 145 个锐化边缘超阈样本也没有减少。

**因此不纳入该候选，保留引擎、默认以及历史照片原样。** 连续控制给出有验证的逐张调节；重构模型还需要包含已知灯面/周边边界的真实手机 JPEG 和 RAW 样本评估。两个照片对照是公开基准 JPEG，不是实拍 800T 负片。

## Reproducing the checks

Use Linux, a C++17 compiler, and Python with NumPy and `colour-science==0.4.7` installed. The commands consume only local spectral inputs and do not run on Android. Source JPEGs for the held-outs are linked in [the existing spatial validation](FILM_LAB_VALIDATION.md#spatial-tests).

```bash
set -eu
work="$(mktemp -d)"
export SPK_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1
PYTHONPATH=tools/quality python3 - "$work" <<'PY'
from pathlib import Path
import sys
import film_matrix as fm

work = Path(sys.argv[1])
wedge = work / "wedge"
halo = work / "halo"
for folder in (wedge, halo):
    folder.mkdir()
routes = fm.routes()[2]
(wedge / "default.csv").write_text(fm.run_probe(fm.compile_probe(wedge, 2, True), wedge, routes))
fm.compile_probe(halo, 2, True, "halo_profile")
PY
python3 tools/quality/colour_intents.py --shipping --headroom "$work/intents.csv" --lights "$work/lights.csv"
python3 tools/quality/film_release_ledger.py "$work/wedge/default.csv" "$work/intents.csv" "$work/lights.csv" "$work/ledger.csv"
python3 tools/quality/halo_daylight.py "$work/halo/halo_profile" > "$work/daylight.json"
```

Host Compose and the published native interface verify controls and recipe values; GPU parity, phone performance and visual match to film scans are not established here.
