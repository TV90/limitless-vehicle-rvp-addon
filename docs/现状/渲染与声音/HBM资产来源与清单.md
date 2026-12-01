# HBM 资产来源与清单

核对基线：2026-12-01 当前工作区。本轮逐一检查下表 14 个目标文件并重新计算 SHA-256；哈希描述当前目标文件，不表示与某个上游提交逐字一致。

## 1. 来源与声明

项目根 [LICENSE](../../../LICENSE)为 GPLv3 全文，[gradle.properties](../../../gradle.properties)的 `mod_license` 为 `GNU General Public License v3.0`。[THIRD_PARTY_NOTICES](../../../THIRD_PARTY_NOTICES.md)记录 HBM NTM Rebirth 来源项目 `10MeV/HBM-NTM-Rebirth`、原许可声明 LGPL-3.0-only、资产复制与代码移植范围。本文沿用仓库已有来源声明，不重新作法律判断，也未在线核对上游仓库最新版本。

当前项目保留这些资源，不再将其标为“待替换”。`flare.png` 的本地修改说明仍以第三方声明为入口；下表已使用修改后的当前文件哈希，不能继续采用复制时的旧哈希。

## 2. 当前资源与 SHA-256

上游路径根据项目既有来源记录保留；目标链接指向本项目当前实际文件。目标完整路径由链接可查。

| 用途 | 来源记录中的 HBM 路径 | 当前 RVP 目标 | 当前 SHA-256 |
| --- | --- | --- | --- |
| 核爆、普通爆炸云团 billboard | `src/main/resources/assets/hbm_ntm_rebirth/textures/particle/particle_base.png` | [particle_base.png](../../../src/main/resources/assets/ywzj_rvp/textures/nuclear/particle_base.png) | `4102E5282A45DE86CC02C68C4EA18BFEA868F4FD621AEC038239BDB7A882207A` |
| 核爆初始 flare | `src/main/resources/assets/hbm_ntm_rebirth/textures/particle/flare.png` | [flare.png](../../../src/main/resources/assets/ywzj_rvp/textures/nuclear/flare.png) | `2963CE94694C8A039BD3BD0439D19C798F65BE5B6A36E0E65FB55AF57E514E4A` |
| `bomb` 平面冲击波 | `src/main/resources/assets/hbm_ntm_rebirth/textures/particle/shockwave.png` | [shockwave.png](../../../src/main/resources/assets/ywzj_rvp/textures/nuclear/shockwave.png) | `FD40104F7ECB9BF11001EC96FD0A2E3A0C57806148CE44257F250833BEF43E29` |
| 核爆延迟音效 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/nuclear_explosion.ogg` | [nuclear_explosion.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/nuclear_explosion.ogg) | `B4557E6F061041F8EF348149CD107A920915108B00EB82AF623CB0E2E7FC487D` |
| `bomb` 近距离爆炸音效 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_large_near.ogg` | [explosion_large_near.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_large_near.ogg) | `D18164AFA4036340342A38E430C7C5E3557919EC3B4B6A8317E67AB5E618280C` |
| `bomb` 远距离爆炸音效 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_large_far.ogg` | [explosion_large_far.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_large_far.ogg) | `536611EE375F430A15F3EF511C7CC58AC736B30EB4557CBA506AEDC6399390EB` |
| `shell` 近距离音效变体 1 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_small_near1.ogg` | [explosion_small_near1.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_small_near1.ogg) | `E6135F121C775AFAAE3AFEDBF578ED5296801FA960C15C400CD160FCF7179861` |
| `shell` 近距离音效变体 2 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_small_near2.ogg` | [explosion_small_near2.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_small_near2.ogg) | `2AF3AE36B192F68588DA3B066CAC44C13F82B519777C0E99C484D968E5E48385` |
| `shell` 近距离音效变体 3 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_small_near3.ogg` | [explosion_small_near3.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_small_near3.ogg) | `956ED783FFA1D6153099F8C36E5044256748AC1D514352DC20B5912A3F8E4AD3` |
| `shell` 远距离音效变体 1 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_small_far1.ogg` | [explosion_small_far1.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_small_far1.ogg) | `D628EB92ACA29EE9A27FFA93E383C07FFABC6B17B7EF2A2905BE534865D6A71E` |
| `shell` 远距离音效变体 2 | `src/main/resources/assets/hbm_ntm_rebirth/sounds/weapon/explosion_small_far2.ogg` | [explosion_small_far2.ogg](../../../src/main/resources/assets/ywzj_rvp/sounds/nuclear/explosion_small_far2.ogg) | `9EC9B44FBF4B0656790B9DAE60020375E8D40CF1A6D7230A59A016D16F7B90A7` |
| 球形冲击波 shader 描述 | `src/main/resources/assets/hbm_ntm_rebirth/shaders/core/warp_world.json` | [warp_world.json](../../../src/main/resources/assets/ywzj_rvp/shaders/core/warp_world.json) | `E2F6B1FA409B83C69FEDD4EB8BCE21620DF591AE872334274316D0319D4993A7` |
| 球形冲击波 vertex shader | `src/main/resources/assets/hbm_ntm_rebirth/shaders/core/warp_world.vsh` | [warp_world.vsh](../../../src/main/resources/assets/ywzj_rvp/shaders/core/warp_world.vsh) | `60B3151E565A3DE3C133B55A78BAE3FCDA85B583F3C21DC3E5C0921277D56AEA` |
| 球形冲击波 fragment shader | `src/main/resources/assets/hbm_ntm_rebirth/shaders/core/warp_world.fsh` | [warp_world.fsh](../../../src/main/resources/assets/ywzj_rvp/shaders/core/warp_world.fsh) | `9FC5AA9767728029C8E52222CE5D9EB0A4E83D7341D548E67117D4B965B4D8EE` |

## 3. 当前代码对应关系

| 来源行为记录 | 本项目入口 | 运行职责 |
| --- | --- | --- |
| 小／大爆炸云团及旧声速延迟 | [RVP_ExplosionVisualManager](../../../src/main/java/org/ywzj/rvp/client/nuclear/RVP_ExplosionVisualManager.java) | HBM 样式 shell／bomb 回退视觉及声音 |
| 核爆生成与环流 | [RVP_NuclearVisualManager](../../../src/main/java/org/ywzj/rvp/client/nuclear/RVP_NuclearVisualManager.java) | 核爆云团、声音、寿命与可见细节 |
| 云团运动和颜色公共部分 | [RVP_ShockwaveCloudField](../../../src/main/java/org/ywzj/rvp/client/visual/shockwave/RVP_ShockwaveCloudField.java) | 当前核爆与威尔逊效果共享的云团算法 |
| 核爆球形折射 | [RVP_NuclearShockwaveRenderer](../../../src/main/java/org/ywzj/rvp/client/nuclear/RVP_NuclearShockwaveRenderer.java) | 独立核爆球壳生命周期和绘制 |
| 火箭尾焰粒子参考 | [RVP_RocketFlameParticle](../../../src/main/java/org/ywzj/rvp/client/particle/RVP_RocketFlameParticle.java) | RVP 自身命名空间的尾焰／尾迹实现 |

这些类位于 RVP 内；并不依赖加载 HBM 模组。是否实际触发某个特效仍由武器配置和调用链决定，资源存在不代表所有武器使用该特效。声音事件与当前文件检查见[声音距离与播放列表](声音距离与播放列表.md)。

## 4. 维护与验证步骤

1. 替换素材前确认使用它的全部视觉及声音入口；粒子底图由多种爆炸效果共享，不能只检查一个预览。
2. 保留既有来源、许可及修改说明。文件变化后重新计算目标哈希并更新此表；事件名与采样路径变化时同步 `sounds.json` 和实际引用方。
3. 可在项目根用 `Get-FileHash -Algorithm SHA256 -LiteralPath <目标文件>` 复算，并与表中值比较。
4. 贴图变化还需实机检查透明边缘、缩放与遮挡；Shader 变化另跑实际 GPU 验证；音频变化另检查事件解析和近远听感。

本轮完成的是目标文件存在性与当前哈希核对，没有重新比对上游文件、启动 GPU 测试或听取音频。
