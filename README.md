# Level Scaling（等级强化）

*Turn experience levels into a build: every level gives you a point to spend, and every mob in the world rolls a level of its own.*

Levels stop being just an enchanting fee. Spend points across eight attribute lines — health, damage, armor, healing, hunger — and push a line deep enough and every point in it gets stronger. Meanwhile mobs level up around you, spend their own points and pick up gear as they climb: early game is easy, mid game tightens, and a finished build pushes the world back.

`NeoForge 1.21.1` · client + server required · no dependencies · MIT

**你的经验等级不再只是附魔的门槛。可以用来强化你自己；同时世界里的每只怪都有了自己的等级，会随等级变强、穿装备、拿武器**

难度曲线是双向的：前期怪比你弱，中期越打越硬，等你把点数堆起来，又会重新压回去

- 版本：`1.0.0-1.21.1` 客户端与服务端都要装，无前置模组
- 作者：Neo-Moyelle ｜ 许可：MIT

## 在游戏中：

* 物品栏右上角多了一个「升级」小按钮
* 怪头顶多了等级、提升、装备的小字信息
* 打怪掉落的经验与玩家和怪的等级有关

## 强化自己：

点开「升级」按钮出现加点界面

- 每升`1级`得`1点`，总点数有上限（默认`2500点`），单属性也有上限（默认`500点`）
- 默认 **八个属性无法全部点满**，最多只能点满五个（可以在配置文件中更改`maxTotalPoints`最大点数）
- **每`100点`升一档**，档位越高每点提升越多
- 按住`Shift`每次加`10点`，`Ctrl`每次加`100点`
- 点`重置`需要按住`Shift`

点数不够时会自动排进**预分配**：不生效，直到升级后拿到新点数，会按顺序自动补充
死亡后玩家掉的等级点数会自动转成预分配点数

### 八个属性

| 属性 | 含义 |
| --- | --- |
| 基础生命 | 增加最大生命值 |
| 生命倍率 | 生命值的最终乘区 |
| 基础伤害 | 增加基础伤害值 |
| 伤害倍率 | 伤害值的最终乘区 |
| 护甲倍率 | 护甲值的最终乘区 |
| 治疗速率 | 自然回血速度乘区 |
| 治疗倍率 | 治疗值的最终乘区 |
| 饱和倍率 | 饱和度的乘区 |

## 世界里的怪

- 每只怪生成时会带有**自己的等级**，以附近玩家的等级为基准，分普通 / 弱化 / 精英三档
- 等级决定它的强化点数，点数分别提升生命、伤害、护甲、击退抗性、移速。（默认和平生物有等级，但没有强化点数）
- 修改了原版**穿装备、拿武器**的怪的概率：等级越高，穿/拿的概率、材质、附魔及其数量越高
- 有一定的**等级压制**

### 生物头顶的铭牌

从上到下依次是：

```
装备 / 武器  （铁剑 · 保护 II）
加成词条     （生命 +180%  伤害 +95%）
等级         （Lv.64）
```

- 默认只有**准星指向的生物**显示完整信息，其余生物只显示等级
- 等级颜色：红 = 很可能比你强，灰 = 很可能比你弱，白色 = 与你差不多
- 玩家之间可以互相看到等级；蹲下时默认隐藏
- 显示内容、距离、字号，可在配置文件中更改

## 经验

击杀经验 = 原版经验 × 怪物等级放大 × 等级差倍率

打比自己低很多的怪，经验会衰减到几乎没有\
打比自己高很多的怪，收益很高（但也很可能会把你打死）

## 配置

**游戏内更改**：推荐装上 `Configured` 模组，装好之后在模组列表里选中 Level Scaling 点`配置`就能直接在游戏里改（多数改动需重启生效）\
未装`Configured`也能改（只是用起来没有`Configured`顺手）

**改文件**：

- `config/levelscale-common.toml` —— 所有数值：每级强化点数、总点数池、档位系数、怪的强化倍率、 装备概率、经验曲线、压制曲线等等
- `config/levelscale-client.toml` —— 客户端渲染：铭牌显示内容、距离、颜色、字号等

可先具体游玩测试后再更改配置（如有问题也可以提出） 

## 命令

```
/levelscale info [玩家]                                   指定玩家的等级、点数、实际数值等信息
/levelscale alloc add|remove|set <属性> <点数> [玩家]
/levelscale alloc pre add|remove|set <属性> <点数> [玩家]
/levelscale alloc reset [玩家]                            清空加点
/levelscale mob                                           最近一只生物的词条明细
/levelscale difficulty set <easy|normal|hard> [玩家]      更改指定玩家难度
/levelscale maid ...                                      车万女仆联动（如果有装）
```

- 不填玩家默认是本玩家；填其他玩家时需要至少`op=2`的管理员权限
- 难度是**每个玩家单独**的：影响精英出现概率、精英的等级、等级分布范围等

## 联动

- **Configured（配置界面）**：推荐安装，用于在游戏内直接改配置（不装也能改，用模组自带的界面）
- **车万女仆**：可选的联动，女仆可以像玩家一样有点数（默认与主人等级一致）
- **生于混沌**：铭牌显示，怪物增强。
- **Pehkui**：可选，装了之后铭牌可以跟随模型尺寸缩放

## 兼容

可能会与改写护甲减伤公式的战斗类模组冲突（如果报错了，确定是这个模组与某个模组的问题记得发日志）