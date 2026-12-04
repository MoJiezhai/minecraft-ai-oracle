# Minecraft AI Oracle 代码实现方案

目标为 Minecraft Java 1.21.11 / Fabric。首个端到端交付场景是两名玩家在同一区域各写入一个空白神谕：两件物品记录同一则 AI 启示，其中一人抵达目标时，只有该玩家收到揭晓。随后验证连续领取、跨区探索和续写。

## 1. 工程入口与资源

使用 Java 21、Gradle Wrapper、Fabric Loader 和 Fabric API。创建工程时选择 1.21.11 模板，固定相互兼容的依赖版本，统一使用 Mojang mappings。工程验收依次运行 `gradlew.bat build`、`runClient` 和 `runServer`（后两项为 Gradle 任务）。1.21.11 使用支持重映射的 Loom 配置。[Fabric Loom 文档](https://docs.fabricmc.net/develop/loom/)

建议模组 ID 为 `ai_oracle`，下列路径以 `src/main` 为根。Java 的业务包名列在第二节。

| 文件 | 实现内容 |
| --- | --- |
| `resources/fabric.mod.json` | 注册公共入口 `OracleMod`。物品、勘察、发放与 AI 请求通过逻辑服务端执行 |
| `resources/data/ai_oracle/recipe/blank_oracle.json` | 无序配方，纸、墨囊、羽毛各一，产出一个 `ai_oracle:blank_oracle` |
| `resources/assets/ai_oracle/` | 为 blank_oracle、written_oracle 配置物品定义、模型和语言键；首轮可复用原版纸张及书页素材 |
| `java/…/OracleMod.java` | 注册两种最大堆叠数为 1 的物品、铭文数据组件和空白神谕的创造栏入口。服务启动时创建该存档专属运行实例，结束 tick 时推进任务，停服时取消请求并释放实例 |

## 2. 领域接口与记录

以下签名描述项目内契约。Fabric 事件、物品与坐标类型只进入游戏适配层。AI 工作线程接收不可变快照。

```java
interface StoryGenerator {
    CompletionStage<BatchDraft> generate(GenerationRequest request);
}

record RegionKey(String dimension, int cellX, int cellZ) {}
record SegmentKey(RegionKey region, int batch, int ordinal) {}
record Inscription(SegmentKey segment, String regionLabel, String intro, String clue) {}
record Progress(int claimed, int completed) {}

record RelicCandidate(String itemId, String name, String lore, String conditionHint,
                      List<String> enchantmentHints) {}
```

| 包与类 | 核心方法 | 数据归属 |
| --- | --- | --- |
| region.RegionResolver | resolve(dimension, position) | 计算区域键，首次创建时保存锚点 |
| survey.SurveyJob | step(loadedWorldView, budget) | 持有扫描游标、已观测格、待搜索队列；输出带版本的 SurveySnapshot |
| story.BatchCoordinator | ensureBatch(region, batchNumber) | 对同一区域的同一待生成批次合并请求，管理超时与重试 |
| story.BatchValidator | validate(request, draft) | 将通过校验的草案转换为不可变 StoryBatch，分配正式片段键 |
| storage.OracleWorldData | appendBatch、progress、recordClaim、recordArrival | 保存区域快照、顺序追加的批次、人物和玩家进度 |
| item.OracleUseService | useBlank(player, hand)、readWritten(stack) | 校验手持物、写入全文、展示原文 |
| exploration.ArrivalTracker | tick(server) | 按玩家与区域检查最早已领未完成片段 |
| item.MythicRelicService | roll、validate、create | 在已完成的神话目标点执行一次幂等遗物判定，并生成带名称、描述和来源的原版物品 |

世界存档使用一个带 schemaVersion 的 SavedData，挂到主世界数据存储，区域键内保留实际维度。每次成功追加或推进均标脏。使用 Codec 分别编码快照、批次、进度与物品铭文。加载时先读取版本，再校验引用与进度范围；未知版本或坏记录应报告并保留原数据。物品同步组件只携带铭文，目标坐标和揭晓保留在服务端。[Fabric 世界存储](https://docs.fabricmc.net/develop/serialization/saved-data) · [Fabric 物品数据组件](https://docs.fabricmc.net/develop/items/custom-data-components)

## 3. 区域键与分帧勘察

建议每维度按 256 格划分正方形网格。持久化初始出生位置作为主世界网格原点，使出生区域居中。横轴用 floorDiv(x − originX + 128, 256)，纵轴对 z 同样处理，覆盖负坐标。出生区以初始出生点为锚；其他区域以首次使用的位置为锚并保存。后续使用同一键直接复用。勘察边界取所属格与锚点半径 128 格的交集；方位线索均相对该区域锚点，并向玩家显示锚点位置或可识别名称。

1. 启动后为出生区域排队，其他区域首次使用时排队。每 tick 轮转活动区域，共享初始 256 个格位的工作预算。扫描、可达性搜索均保存游标。
2. 通过只查已加载完整区块的接口获取地表和邻格；缺失区块记为待观察，下次自然加载后再排队。只在服务端线程读取方块。
3. 从锚点安全站立格做四邻域广度优先搜索，逐边验证支撑、碰撞净空、一步高差及危险流体。为连通地表提取岸边、林缘、高点等事实。选点保留事实 ID、坐标、方位和距离；目标中心间距大于两倍触发半径。
4. 当前观测轮结束且有至少两个合格地点时冻结快照。数量不足且存在未加载区块则等待；范围已查完则返回地标不足。重启可重建未完成游标，已提交批次继续引用原快照。

## 4. AI 请求、校验与追加

GenerationRequest 包含区域与锚点说明、快照版本、目标和事实清单、期望批次号、已有人物及历批剧情摘要。持久化每批摘要与关键揭晓，续写时携带既有事实、未解线索和最近一批原文。模型可以重访旧地点并写出新的发现。同一批内每段使用不同目标。

适配器从服务端本地配置读取端点、模型和密钥，用异步 HTTP 调用支持结构化响应的服务。配置示例留空，真实配置加入忽略规则；错误日志记录请求标识和错误类型。供应商选定后仅替换调用及响应解析。提示中要求模型创作人物、剧情、引子、自然语言线索和到达后的揭晓，返回如下字段：

```text
BatchDraft(summary, people[], segments[])
PersonDraft(ref, name, background)
SegmentDraft(targetId, factIds[], personRefs[], intro, clue, reveal)
```

按数组顺序分配 ordinal。校验段数为 2 至候选目标数、批内目标唯一、文本非空、引用均可解析、目标所依赖的地标出现在该目标的事实集合中。旧人物通过稳定 ID 引用，新人物在提交时分配区域内唯一 ID。结构校验能拦截伪造引用；自然语言是否误导由实地试玩验收。

ensureBatch 先查持久化批次，再查运行中的请求。回调通过 server.execute 返回游戏线程，比对服务实例、请求标识、快照版本及下一个批次号，全部吻合才整体追加。旧响应丢弃。断网、超时、格式错误或配置缺失时记录错误并保留空白神谕，下次使用可重试。加载已有档案时，未完成请求恢复为可重试状态。

## 5. 领取与探索的状态转换

对每个（玩家 UUID，区域键）保存 Progress。将各批次的 segments 按顺序串联，使用从零开始的下标。始终满足 `0 ≤ completed ≤ claimed ≤ 已提交片段总数`。因此当前探索目标可由 completed 推导，领取下一则的下标为 claimed。跨批次只追加，使旧下标和已写入的 SegmentKey 始终稳定。

| 服务端事件 | 操作与结果 |
| --- | --- |
| 使用空白神谕，有可领片段 | 读取下标 claimed，构造含区域、批次、段号及引子和线索全文的 written_oracle。同步复核手中仍有空白物品和原进度，在同一服务端处理内替换手持物、递增 claimed 并标脏 |
| 使用空白神谕，尚无可领片段 | 启动或复用勘察／下一批生成任务，告知玩家就绪后再次使用。回调只提交区域档案，玩家换手、离线或跨区都不会错发 |
| 使用已写神谕 | 从物品自身读取原文。转交后的持有人可阅读；探索资格仍取自领取人的进度 |
| 每 10 tick，completed < claimed | 对在线玩家有待探索的每个区域读取下标 completed；同维度且与目标中心三维距离平方 ≤ 36 时，复核活动片段、递增 completed、标脏并发送揭晓。每个区域每轮至多推进一段 |
| completed = claimed | 等待新的领取。若仍有已领的后续片段，前一次递增会自动使下一段成为活动目标 |

追加由“已领完当前可用内容”触发，玩家可以先领多件再出发。停留在上一批末段目标时，如下一批首段重用该地点，应等玩家离开并再次进入后触发；保存待离开标记，重登时沿用。

## 6. 按可验证结果拆分开发

| 顺序 | 提交内容 | 完成判据 |
| --- | --- | --- |
| 1 | 工程、物品注册、配方、资源 | 专服与客户端启动；背包 2×2、工作台换位各产出一个不可堆叠的空白神谕 |
| 2 | RegionResolver、SurveyJob | 负坐标和边界归区稳定；测试地形排除隔崖、无净空和危险路径；未加载区块不会被扫描激活 |
| 3 | 数据模型、Codec、发放及抵达逻辑 | 用两段与五段档案验证连续领取、提前经过后续目标、跨批推进、重启与转交；读档后原文逐字相同 |
| 4 | 模型适配器、校验器、批次协调器 | 真实请求生成并追加完整故事；两人同时请求只追加一批；超时、坏引用、重复目标和迟到响应均不改变已有批次与领取进度 |
| 5 | 生存模式端到端试玩 | 两人从合成开始，在出生区领多则、按序抵达、续写一批，再到新区写入；退出重进后继续。记录现场能否凭 AI 线索找到地标，以及末段揭晓是否呼应开头 |

## 7. 当地神话遗物扩展

神话目标点可以生成与当前故事有关的原版物品。候选范围包括武器、工具和装备，也包括骨头、头颅、泥土等低价值或看似普通的物品。普通物品只有在故事明确赋予人物、地点或事件来源时才作为遗物候选；没有合理候选时允许该目标点不掉落遗物。

AI 只提供候选原版物品 ID、名称、描述和叙事状态建议。服务端负责校验物品是否存在、是否允许生成、附魔是否兼容、耐久是否适用，并独立执行遗物概率判定。关键遗物使用较低的生成概率，骨头、泥土等不要求唯一的材料遗物使用相对较高的生成概率。概率分层属于可配置的平衡规则，不能由 AI 临时决定。遗物来源、神话章节、目标点和追寻实例需要写入稳定记录，目标点奖励判定必须幂等，避免重复到达、重登或重启造成重复生成。

首版实现顺序如下：

1. 为每个神话目标点增加一次性奖励状态和遗物候选数据，并为候选标记关键遗物或普通材料遗物类别。
2. 使用原版 `ItemStack` 生成遗物，写入自定义名称、描述和来源数据；普通物品不得伪造耐久或附魔。
3. 支持骨头、泥土及原版可用的头颅类型。任意人物头颅只有在当前版本有合法生成方式时才纳入候选。
4. 先完成掉落、失败记录和幂等恢复，再加入附魔、耐久磨损和显现动画。

验收应覆盖普通材料遗物、关键遗物较低概率、材料遗物较高概率、无合法候选、重复抵达、服务器重启、遗物掉落后的拾取，以及 AI 返回无效物品 ID 的情况。

首轮工程决策为 256 格网格、区域内独立推进、生成完成后再次使用领取。网格算法一旦进入存档，应连同版本保存，以免日后修改尺寸导致旧神谕指向其他区域。
