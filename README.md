# 🔮 Prism

> 一个轻量级、可配置的推荐系统工程框架

[![Java](https://img.shields.io/badge/Java-25-orange)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0-green)](https://spring.io/projects/spring-boot)
[![License](https://img.shields.io/badge/License-MIT-blue)](LICENSE)

```mermaid
flowchart LR
    C[YAML / JSON] --> P[PipelineCompiler]
    R[PluginRegistry] --> P
    P --> E[ExecutionPlan]
    E --> X[PipelineExecutor]
    X --> T[Trace / Explain]
    X --> M[Metrics]
```

## 这是什么？

Prism 是一个**推荐系统的工程框架**，帮你把推荐流程标准化。

想象一下，你要做一个"猜你喜欢"功能：

1. 先从多个地方找候选内容（召回）
2. 过滤掉不合适的（过滤）
3. 按相关性排序（排序）
4. 最后展示给用户（填充详情）

Prism 把这些步骤**流水线化**，你只需要：

- 写好每个步骤的逻辑（Strategy）
- 配置好执行顺序（YAML）

剩下的事情框架帮你搞定。

## 🎯 适合谁用？

- 想快速搭建推荐系统原型的开发者
- 学习推荐系统架构的同学
- 需要 A/B 测试能力的团队

## 🚀 快速开始

```bash
git clone https://github.com/xi-mad/prism.git
cd prism
# 使用 JDK 25，Maven 已配置预览特性
mvn test
# 启动 Web 演示（首次启动前先安装 prism-core 到本地仓库）
mvn -pl prism-core install -DskipTests && mvn -pl prism-demo spring-boot:run
```

### 纯 Java 嵌入（`prism-core` 零 Spring 依赖）

在业务项目中仅引入 `prism-core`（~96 KB，运行时只依赖 Jackson + SLF4J）：

```xml
<dependency>
    <groupId>com.ximad</groupId>
    <artifactId>prism-core</artifactId>
    <version>0.4.0-SNAPSHOT</version>
</dependency>
```

```java
Prism prism = Prism.builder()
        .withBuiltins() // 内置 ExperimentStrategy / MaxScore / WeightedScore / RRF / Performance / Deduplication
        .recall("HotRecall", (ctx, step) -> List.of(new RecommendItem("item-1", "JOB")))
        .fusion("CombMNZ", (hits, params) ->
                hits.stream().mapToDouble(h -> h.weight() * h.item().getScore()).sum() * hits.size())
        .build();

var result = prism.recommendWithTrace(
        new RecRequest("alice", "1", "home", Map.of(), 20, true),
        "pipeline: [{id: r, type: recall, strategy: HotRecall}]");
```

## 🌐 Web 演示

启动后访问 **http://localhost:9990/** 可体验完整功能：

- 📝 **YAML 配置编辑器** - 实时编辑完整配置
- 🎯 **可用策略列表** - 查看所有已注册策略
- 📊 **推荐结果展示** - 卡片式结果展示
- 🔍 **执行追踪** - Debug 模式下查看完整 Trace

## v0.4 · 用节点搭建推荐流程

配置只接受新版 `pipeline`，支持 YAML 和 JSON。每个节点需要唯一的 `id` 和 `type`。同一种节点可以多次使用。下面的流程先并行准备画像与请求特征，再召回、融合、粗排、精排和补全详情。

```yaml
scenarioId: home
interceptors: [Performance, Exposure]
timeouts: {default: 1000}
pipeline:
  - id: prepare
    type: parallel
    nodes:
      - {id: profile, type: profile, strategy: MockProfile}
      - {id: context, type: feature, strategy: RequestFeatures}
  - id: retrieve
    type: recall
    steps:
      - {name: VectorRecall, weight: 1.2}
      - {name: HotRecall, weight: 1, params: {count: 30}}
  - {id: merge, type: fusion, strategy: RRF, params: {k: 60}}
  - {id: seen, type: filter, strategy: ExposureFilter}
  - {id: coarse, type: rank, strategy: LinearModel, limit: 40}
  - {id: fine, type: rank, strategy: MMoERank, limit: 20}
  - {id: details, type: hydration, strategy: DetailHydration}
```

完整实验配置见 [home.yaml](prism-demo/src/main/resources/static/home.yaml)。Web 编辑器和启动模拟共用这份文件。使用 JDK 25 执行 `mvn clean package` 后，可以单独运行模拟：

```bash
java --enable-preview -jar prism-demo/target/prism-demo-0.4.0-SNAPSHOT.jar --prism.simulate=true --spring.main.web-application-type=none
```

### 节点语义

- 普通节点使用 `strategy` 和可选的 `params`，也可以使用 `steps` 列表。排序与融合节点各接收一个策略。召回、融合、排序、重排可用 `limit` 截断输出。
- `experiment` 根据 `experiments[].groups` 分配 0–999 桶。后续节点用 `when: {experiment: feed, variant: explore}` 选择分支。每个条件单独判断，未命中记为 `SKIPPED`。无条件节点始终执行。
- `parallel.nodes` 支持画像、请求特征和召回。一个组最多一个画像节点。兄弟节点独立运行，全部成功后按声明顺序合并，依赖同组结果的步骤放到组后。多路召回用一个 `recall.steps` 可保留部分成功通道，独立召回节点会替换已有候选。
- `fusion` 按物料 ID 合并理由，特征冲突时优先保留首条。支持最大分数 `MaxScore`、加权求和 `WeightedScore`、按通道排名求和 `RRF`。RRF 每个命中的贡献为 `weight / (k + position)`，位置从 1 开始。使用融合时省略 `Deduplication` 拦截器。
- `feature` 按插件名和参数在单次请求内复用结果。批量推理合并请求特征和物料特征，同名时物料优先。`prism-demo` 中的 `LinearModel` 为本地批量推理示例，`MMoERank` 等为模拟策略。
- `timeoutMs` 覆盖 `timeouts` 的大写阶段名，阶段名覆盖 `default`，单位为正整数毫秒。超时覆盖节点任务，外部调用需设置独立超时并响应中断。

### 接口与场景版本

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/api/recommend` | 传入配置或选择已发布场景 |
| GET | `/api/strategies` | 按类型列出插件名称 |
| GET | `/api/plugins` | 插件类型、实现方式和参数定义 |
| GET | `/api/metrics` | 请求及阶段按状态累计的调用次数、总耗时 |
| POST | `/api/scenarios/{name}/versions` | 校验、编译并激活新版本，配置的 scenarioId 必须与路径一致 |
| GET | `/api/scenarios/{name}/versions` | 查询当前版本和最新版本 |
| GET | `/api/scenarios/{name}/versions/{version}` | 读取指定版本的配置原文 |
| PUT | `/api/scenarios/{name}/active/{version}` | 切换或回滚到指定版本 |

以下示例用 Python 3 将 YAML 文件封装成 JSON 请求体。发布后直接复用编译好的执行计划。省略 `version` 会使用当前激活版本。

```bash
base=http://localhost:9990/api
python3 -c 'import json,sys; print(json.dumps({"config":sys.stdin.read()}))' < prism-demo/src/main/resources/static/home.yaml |
  curl -sS "$base/scenarios/home/versions" -H 'Content-Type: application/json' --data-binary @-
curl -sS "$base/recommend" -H 'Content-Type: application/json' \
  -d '{"scenario":"home","userId":"alice","version":1,"debug":true}'
curl -sS -X PUT "$base/scenarios/home/active/1"
```

也可以直接传入 `{"userId":"alice","config":"pipeline: [{id: hot, type: recall, strategy: HotRecall}]"}`。内联配置每次请求单独编译。

**部署范围**：场景版本与指标保存在当前 JVM 内，重启清空，多实例之间不共享。管理接口未接入鉴权，适合本地开发与演示。

### 结果与追踪

| HTTP | status | 说明 |
|---|---|---|
| 200 | SUCCESS | 正常完成，允许零条 |
| 200 | PARTIAL | 部分召回通道失败，保留成功结果 |
| 400 | INVALID_CONFIG | 配置解析或校验失败 |
| 500 | FAILED | 全部召回通道失败或节点执行异常 |
| 504 | TIMEOUT | 节点超时 |

执行失败时返回空 `items`、`failedStage` 和 `error`。过滤异常或超时会中止流程。曝光仅在全部节点完成后记录。未知场景或版本返回 HTTP 404。

设置 `debug: true` 后查看 `trace.nodes[节点ID]` 的耗时、状态和插件日志，以及 `trace.explain[物料ID]` 的召回来源、分数、排名、节点截断和过滤原因。启用 `Performance` 还会保存节点输入输出 ID。

### 添加插件

- **纯 Java 接入**：实现对应策略接口（如 `IRecallStrategy`、`IFusionStrategy`、`InferenceClient`），通过 `Prism.builder()` 注册；如需编译期参数校验，同时实现 `PluginRegistry.Parameterized`。
- **Spring Boot 接入**：将策略或拦截器注册为命名 Spring Bean，`PrismAutoConfiguration` 会自动装配到 `Prism`（可覆盖或补充 `.withBuiltins()`）。

推理结果必须与输入行数和顺序一致，每个分数都必须为有限数值。

## 🔧 技术栈

- **Java 25 LTS** - 虚拟线程、结构化并发（`StructuredTaskScope`）、`ScopedValue`
- **prism-core** - 纯 Java 轻量核心（仅依赖 Jackson + SLF4J，零 Spring）
- **prism-demo** - 薄 Spring Boot 4 Web 演示壳

## 📁 项目结构

```
prism-core/src/main/java/com/ximad/prism/
├── Prism.java  # 统一门面 + Builder
├── builtin/    # 内置通用组件 (RRF/WeightedScore/MaxScore, Experiment, Dedup, Performance)
├── config/     # 配置模型 (ScenarioConfig)
├── core/       # 领域模型与上下文 (RecContext, ProcessTrace, UserProfile, ExpConfig)
├── engine/     # 编译、执行、注册表、场景目录与指标
└── plugin/     # 策略与拦截器扩展接口

prism-demo/src/main/java/com/ximad/prism/demo/
├── PrismApplication.java       # Spring Boot 启动类
├── PrismAutoConfiguration.java # Spring Bean 自动装配到 Prism
├── RecommendController.java    # REST API
├── AppSimulation.java          # 命令行模拟
├── ExposureInterceptor.java    # 演示曝光拦截器
└── DemoStrategies.java         # 演示策略集
```

## 🤝 贡献

欢迎提 Issue 和 PR！

## 📝 License

MIT
