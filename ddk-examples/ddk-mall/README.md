# 参考应用：商城 (ddk-mall)

用一个完整的业务场景把 DDK 的各个 starter 串起来：下单 → 预占库存 → 支付 → 完成，超时未支付则取消并释放库存。订单、库存、支付三个限界上下文部署成一个应用（模块化单体），上下文之间只通过集成事件协作。

它同时是 DDK 的验收场：每个 starter 都在这里和别的 starter 一起用，组合起来才暴露的问题在这里被发现并修掉。

| DDK 模块 | 在这里做什么 |
|---|---|
| `ddk-core`、`ddk-mybatis` | 聚合、值对象、领域事件；带子表的聚合仓储；乐观锁 |
| `ddk-web-starter` | 统一响应与错误码、从请求头解析顾客身份、接口文档里的错误约定 |
| `ddk-mybatis-starter` | 审计字段自动填充 |
| `ddk-event-starter` | 集成事件：和业务数据一起提交，经 RocketMQ 投递，声明式消费，幂等消费，链路随消息传递；一直失败的消息停进 `t_parked_event`，队列继续往下走 |
| `ddk-concurrency-starter` | 库存按 SKU 加锁，一次锁多个聚合 |
| `ddk-job-starter` | 超时关单的定时任务，多实例下同一轮只执行一次 |
| `ddk-cache-starter` | 商品与库存的缓存 |
| `ddk-projection-starter` | 订单搜索用的读模型：订单变了就标记，提交后刷新，可以整体重建 |
| `ddk-mcp-starter` | 把用例开放成 MCP 工具 |
| `ddk-tracer-starter` | 响应带 `X-Trace-Id`，链路跟随线程池里的任务 |
| `ddk-archguard-starter` | 分层、定时任务、MCP 工具的位置，以及每张表只由一个上下文映射，由测试检查 |
| `ddk-test` | 领域断言，MySQL、Redis、RocketMQ 的测试容器 |

## 运行

默认使用内存 H2，不依赖任何外部组件：

```bash
mvn -pl ddk-examples/ddk-mall -am install -DskipTests
mvn -pl ddk-examples/ddk-mall spring-boot:run
```

连接真实的 MySQL、Redis 和 RocketMQ：

```bash
docker compose -f ddk-examples/ddk-mall/docker-compose.yml up -d
mvn -pl ddk-examples/ddk-mall spring-boot:run -Dspring-boot.run.profiles=compose
```

表结构由 Flyway 在启动时创建，并带三件商品和它们的库存：`SKU-KEYBOARD`（10 件）、`SKU-MOUSE`（50 件）、`SKU-MONITOR`（3 件）。

默认 profile 排除了 Spring Boot 的 Redis 自动配置，应用里没有任何 Redis 连接。两种运行方式有五处差别，业务代码完全相同：

| | 默认 profile | `compose` profile |
|---|---|---|
| 库存锁 | 进程内的锁，只适合单实例，启动时打一条警告 | Redis，多个实例之间互斥 |
| 定时任务的锁 | 放在进程内存里（`ddk.job.lock.store=local`），只适合单实例 | Redis，多个实例里同一轮只有一个执行 |
| 缓存 | 只有进程内的一级（Caffeine） | 商品两级（Caffeine + Redis），库存只用 Redis |
| 链路与指标 | 产生但不上报 | 加上 `observability` profile 后经 OTLP 上报 |
| 上下文之间的消息 | DDK 的进程内转发（`ddk.event.local-delivery`），进程退出就丢，失败不重投 | 先写进事件发布记录，提交后经 RocketMQ 投递，失败可重投 |

## 冒烟命令

默认 profile 是开发模式：不做登录认证，顾客身份放在请求头 `X-Customer-Id` 里，谁都可以伪造。要求登录的版本见下面的「认证与授权」。

```bash
# 下单：只传 SKU 和数量，名称与单价取自商品目录。返回的状态是 PENDING_STOCK
curl -s -X POST localhost:8080/orders -H 'X-Customer-Id: 7' -H 'Content-Type: application/json' \
  -d '{"lines":[{"skuId":"SKU-KEYBOARD","quantity":1},{"skuId":"SKU-MOUSE","quantity":2}]}'

# 查询自己的订单（把 <id> 换成上一步返回的订单号）。库存预占完成后状态变成 PENDING_PAYMENT
curl -s localhost:8080/orders/<id> -H 'X-Customer-Id: 7'

# 库存已经被这个订单预占
curl -s localhost:8080/inventory/SKU-KEYBOARD

# 下一个超出库存的订单：稍后查询，状态是 CANCELLED，取消原因是库存不足
curl -s -X POST localhost:8080/orders -H 'X-Customer-Id: 7' -H 'Content-Type: application/json' \
  -d '{"lines":[{"skuId":"SKU-MONITOR","quantity":99}]}'

# 库存预占完成后支付上下文建好了支付单：查看应付金额和支付期限
curl -s localhost:8080/payments/orders/<id> -H 'X-Customer-Id: 7'

# 支付（模拟渠道，单笔不超过 50000 都成功）。稍后查询订单，状态是 PAID，库存的在库数量随之减少
curl -s -X POST localhost:8080/payments/orders/<id>/pay -H 'X-Customer-Id: 7'

# 换一个顾客查同一个订单：ORDER_NOT_FOUND，不透露订单是否存在
curl -s localhost:8080/orders/<id> -H 'X-Customer-Id: 8'

# 按商品名称搜自己的订单，可以再按状态筛。查的是读模型，刚下的单要过一小会儿才搜得到
curl -s -X POST localhost:8080/orders/search -H 'X-Customer-Id: 7' -H 'Content-Type: application/json' \
  -d '{"keyword":"键盘","status":"PENDING_PAYMENT"}'

# 我的订单
curl -s -X POST localhost:8080/orders/page -H 'X-Customer-Id: 7' -H 'Content-Type: application/json' -d '{}'

# 取消还没支付的订单，预占的库存随之释放，支付单关闭；再取消一次或取消已支付的订单返回 ORDER_NOT_CANCELLABLE
curl -s -X POST localhost:8080/orders/<id>/cancel -H 'X-Customer-Id: 7' -H 'Content-Type: application/json' \
  -d '{"reason":"不想要了"}'
```

下单后 30 分钟没有支付，订单会被关单任务取消（每 30 秒扫描一次）。想马上看到效果，启动时把期限调短：

```bash
mvn -pl ddk-examples/ddk-mall spring-boot:run -Dspring-boot.run.arguments="--mall.order.payment-timeout=1m --mall.order.close-interval=5s"
```

库存的预占和释放由订单的消息驱动，下面的接口用于运营操作和手工验证：

```bash
# 查库存：在库、已预占、可售
curl -s localhost:8080/inventory/SKU-MONITOR

# 为订单 1001 预占；任何一行库存不足，整单都不占
curl -s -X POST localhost:8080/inventory/reservations -H 'Content-Type: application/json' \
  -d '{"orderId":1001,"lines":[{"skuId":"SKU-MONITOR","quantity":2},{"skuId":"SKU-MOUSE","quantity":1}]}'

# 订单支付后扣减，或订单取消后释放；两者都可以重复调用
curl -s -X POST localhost:8080/inventory/reservations/1001/confirm
curl -s -X POST localhost:8080/inventory/reservations/1001/release

# 补货
curl -s -X POST localhost:8080/inventory/SKU-MONITOR/restock -H 'Content-Type: application/json' -d '{"quantity":5}'
```

## 订单搜索：一个读模型

`POST /orders/search` 查的不是订单表，而是另一张为搜索准备的宽表 `t_order_search`：每个订单一行，商品名称拼在一起，带着状态和金额。订单表为写入和一致性而设计，这张表为「按商品名搜、按状态筛、一行展示」而设计。

```text
下单 / 库存确认 / 支付 / 取消（订单的事务）
  保存订单
  标记「这个订单的搜索数据需要刷新」      ← 和订单在同一个事务里提交
提交
  └─ 后台：读取订单现在的状态 → 覆盖 t_order_search 里的那一行
```

- **不管是哪个事件。** 四种事件做的事完全一样：重新读一遍订单，覆盖读模型里的那一行。所以事件乱序、重复都不会让读模型出错。
- **读模型丢了可以重建。** 下面的接口把每个订单都重新刷新一遍，走的是同一段代码：

  ```bash
  curl -s -X POST localhost:8080/orders/search/rebuild     # 返回标记了多少个订单
  curl -s localhost:8080/orders/search/status              # 还有多少个在等待刷新
  ```

- **换存储只换一个类。** 订单上下文只认识 `OrderSearchIndex` 这个端口。默认实现是关系库里的 `LIKE`，另有一个 Elasticsearch 的实现，用 `search` profile 切换：

  ```bash
  docker compose -f ddk-examples/ddk-mall/docker-compose.yml --profile search up -d
  mvn -pl ddk-examples/ddk-mall spring-boot:run -Dspring-boot.run.profiles=compose,search
  curl -s -X POST localhost:8080/orders/search/rebuild     # 把已有的订单灌进新的存储
  ```

  投影、接口、MCP 工具都没有变化。Elasticsearch 是近实时的，写入后约一秒才搜得到；它不可用时刷新会失败并由投影 starter 重试，不丢更新。

## 可观测性

链路和指标一直在产生：每个响应带着 `X-Trace-Id`，日志里有 `traceId`，`/actuator/metrics` 可以查指标。要把它们收集起来看，启动可观测性后端并加上 `observability` profile：

```bash
docker compose -f ddk-examples/ddk-mall/docker-compose.yml --profile observability up -d
mvn -pl ddk-examples/ddk-mall spring-boot:run -Dspring-boot.run.profiles=compose,observability
```

后端是一个容器（`grafana/otel-lgtm`），里面有 OpenTelemetry Collector、Tempo、Prometheus 和 Grafana。应用经 OTLP 上报，Grafana 在 `http://localhost:3000`。

**看一条链路。** 下一单，把响应头里的 `X-Trace-Id` 粘到 Grafana 的 Explore → Tempo 里查询。一次下单是一条完整的链路，跨了三个上下文和三条消息：

```text
http post /orders
└─ mall-order-events publish            「已下单」
   └─ mall-order-events process         库存上下文：预占
      └─ mall-inventory-events publish  「库存已预占」
         └─ mall-inventory-events process   订单上下文：等待支付
            └─ mall-order-events publish    「等待支付」
               └─ mall-order-events process 支付上下文：建立支付单
```

支付是另一次请求，所以是另一条链路：支付 →「支付已完成」→ 订单已支付 →「已支付」→ 库存扣减。

**看指标。** 在 Explore → Prometheus 里：

```promql
# 每个消费组处理了多少条消息
sum by (messaging_destination_name, messaging_consumer_group_name) (ddk_event_consume_milliseconds_count)

# 处理一条消息的平均耗时（毫秒）
sum by (messaging_destination_name) (rate(ddk_event_consume_milliseconds_sum[5m]))
  / sum by (messaging_destination_name) (rate(ddk_event_consume_milliseconds_count[5m]))

# 缓存命中情况：l1_hit、l2_hit、miss
sum by (cache, result) (ddk_cache_access_total)
```

示例里链路是全量采样的，也没有预置 Grafana 面板。

## 接口文档

启动后打开 `http://localhost:8080/swagger-ui.html`。文档按限界上下文分成三组（右上角切换），对应 `/v3/api-docs/order`、`/v3/api-docs/inventory`、`/v3/api-docs/payment`。每一组都带统一的错误响应和全部错误码的清单，这部分由 DDK 的 Web starter 自动补上。

## 给 AI agent 用：MCP 工具

应用在 `/mcp` 上提供 MCP 服务（streamable HTTP），面向客服场景开放了六个工具：

| 工具 | 作用 |
|---|---|
| `search_orders` | 按商品名称和状态搜顾客的订单 |
| `get_order` | 查顾客的一个订单 |
| `cancel_order` | 替顾客取消还没支付的订单；带 agent 生成的 `requestId`，重试同一个请求不会取消两次 |
| `get_payment` | 查订单的支付情况 |
| `get_stock` | 查一个 SKU 的库存 |
| `get_order_reservations` | 查订单占用的库存 |

在 Claude Code 里接入：

```bash
claude mcp add --transport http ddk-mall http://localhost:8080/mcp
```

工具和接口调用同一个应用服务，业务规则只有一份：agent 用别的顾客 ID 查订单同样得到 `ORDER_NOT_FOUND`。只开放了查询和取消；发起支付、补货这类操作没有做成工具。唯一的写工具 `cancel_order` 标了 `@Idempotent`：agent 超时后用同一个 `requestId` 重试，得到 `DUPLICATE_REQUEST`，再用 `get_order` 查结果。请求登记放在 Redis 里，只在 compose profile 下生效；默认 profile 关掉了 concurrency starter，重试已经取消的订单得到 `ORDER_NOT_CANCELLABLE`。每次调用在日志里留一行审计，写明工具、操作者、租户、结果和耗时。开发模式下 `customerId` 就是参数本身；`secure` profile 下它必须是登录的顾客本人，客服可以代任何顾客，见下一节。

## 认证与授权

`secure` profile 要求登录，身份来自认证结果，请求头 `X-Customer-Id` 被忽略：

```bash
mvn -pl ddk-examples/ddk-mall spring-boot:run -Dspring-boot.run.profiles=secure
curl -s -u 7:example_password localhost:8080/orders/page -X POST -H 'Content-Type: application/json' -d '{}'
```

| 谁 | 能做什么 |
|---|---|
| 未登录 | 健康检查、接口文档；其他请求返回 401 |
| 顾客（用户名是顾客 ID） | 自己的订单和支付、查库存；MCP 工具只能查、取消自己的订单 |
| 客服（`support`） | 读模型重建、库存变更和预占查询、actuator；MCP 工具里可以代任何顾客操作 |

- 规则写在 `MallSecurity` 里：URL 按角色授权，MCP 工具的 `customerId` 参数由 `CustomerAccess` 检查，冒充别的顾客得到 `ACTING_FOR_OTHER_CUSTOMER`。应用服务没有改：「别人的订单当不存在」的规则在两种模式下都生效。
- 用户目录只是演示（HTTP Basic，口令都是 `example_password`）。真实项目里换成 OAuth2 资源服务器或企业的身份提供方：只要认证结果的用户名是顾客 ID、角色对得上，`CustomerIdentity` 和其余代码不用改。DDK 不提供认证，只消费认证结果（`OperatorResolver`）。
- `SecureProfileTest` 覆盖了未认证、错误口令、冒充请求头、越权读取和取消、顾客调用管理操作、MCP 参数冒充。

## 上下文怎么协作

```mermaid
sequenceDiagram
    participant C as 顾客
    participant O as 订单上下文
    participant I as 库存上下文
    participant P as 支付上下文
    C->>O: 下单
    O->>O: 保存订单（PENDING_STOCK）和「已下单」消息，同一个事务
    O-->>I: order.placed
    I->>I: 锁住涉及的 SKU，预占库存，登记结果消息，同一个事务
    I-->>O: inventory.stock-reserved / rejected
    O->>O: PENDING_PAYMENT / CANCELLED
    O-->>P: order.awaiting-payment（金额、支付期限）
    P->>P: 建立支付单（PENDING）
    C->>P: 支付
    P->>P: 先提交「要扣款了」，请求渠道扣款，再结算为 PAID
    P-->>O: payment.completed
    O->>O: PAID
    O-->>I: order.paid
    I->>I: 扣减预占的库存
    Note over O: 顾客取消，或关单任务发现超过支付期限
    O-->>I: order.cancelled：释放预占
    O-->>P: order.cancelled：关闭支付单，已收的钱退回
```

虚线都是消息：先和业务数据在同一个事务里登记，提交后经 RocketMQ 投递（默认 profile 下在进程内转发）。


- **上下文互不调用。** 订单不知道库存和支付的存在，只是发出「已下单」「等待支付」「已支付」「已取消」；库存和支付不认识订单的类型，各自定义一份只含所需字段的消息体。支付单需要的金额和期限随消息带过去，支付上下文不回头查订单。
- **消息不会丢。** 消息和业务数据在同一个事务里提交（DDK 的事件 starter 加 Spring Modulith 的事件发布记录），提交之后才投递，投递失败的记录可以重投。
- **重复投递不会重复处理。** 预占用 `IdempotentConsumer` 按消息 ID 去重，并且去重登记和预占在同一个事务里；订单的状态流转和库存的释放本身可以重复执行，不需要额外去重。
- **不依赖消息的先后。** 消息以订单号为 key，同一个订单的消息在同一个队列里，但提交后的投递是并发的，「已取消」有可能比「已下单」先到库存上下文：那时还没有预占，什么都没释放，随后「已下单」又把库存占上了。所以订单上下文收到「库存已预占」时如果订单已经取消，会再发一次「已取消」，把这次晚到的预占释放掉。
- **订单说了算。** 付款和取消可能同时发生：顾客付了款，订单却刚好被取消或超时关闭。订单的状态由乐观锁保证只走一条路，另外两个上下文跟随它：订单最终是已支付，库存扣减；订单最终是已取消，库存释放，支付单关闭，已经收到的钱退回。订单上下文收到「支付已完成」时如果订单已经取消，会再发一次「已取消」来触发退款。
- **请求渠道不靠分布式事务，靠「先登记、再扣款、事后对账」。** 扣款是外部副作用，不随本地事务回滚，所以支付分三步：先单独提交「要请求扣款了」（`charge_requested_at`），再请求渠道，最后在新事务里结算。结算时支付单还在等待支付就记成已支付；扣款期间订单被取消、支付单已经关闭，就立即退款。结算没能完成时（进程崩溃、保存冲突），对账任务 `ReconcilePaymentsJob` 找到这些请求过扣款、却还没有记账或退回的支付单，按支付单标识向渠道查询：扣过款就补做结算，没扣就清掉记录。渠道按支付单标识去重，重复扣款、重复退款、重复对账都是安全的。`PaymentRecoveryTest` 用故障注入覆盖了这几种时序。
- **关单任务的锁不是正确性的前提。** 每个订单在自己的事务里关闭，靠订单状态和乐观锁保证只关一次；`@SchedulerLock` 只是避免多个实例重复扫描。
- **库存不足不是消费失败。** 库存上下文发出「预占失败」并正常返回，订单随之取消；消息不会被反复重投。

## 接入真实系统之前

示例为了能直接运行，有几处只做到了「演示」：

- **支付渠道是模拟的。** 它的账本在内存里，重启就没了。换成真实渠道时，`PaymentChannel` 的三个操作都要对应渠道的接口：扣款和退款以支付单标识作为商户单号（渠道据此去重），查询按商户单号查扣款结果；渠道的异步通知可以和对账任务走同一段结算逻辑。查询不到确定结果时抛异常，留给下一轮对账。
- **对账的节奏。** `mall.payment.reconcile-after`（默认 2 分钟）要长于一次扣款的正常耗时，`mall.payment.reconcile-interval`（默认 1 分钟）决定多久发现一次遗漏。
- **认证是演示级的。** 默认 profile 完全不认证；`secure` profile 用内存里的演示用户，要换成真正的身份提供方，见「认证与授权」。

## 结构

```text
com.example.mall
├── MallApplication
├── platform                 各上下文共用的技术代码：顾客身份、接口文档分组
├── order                    订单上下文，内部是四层
│   ├── adapter/{controller,messaging,job,mcp}
│   ├── application/{command,query,response,service,handler,integration,projection,config}
│   ├── domain/{model,event,acl,error}
│   └── infrastructure/{acl/impl,converter,id,orm,search}
├── inventory                库存上下文，同样是四层；订单在这里只是一个编号
│   ├── adapter/{controller,messaging,mcp}
│   ├── application/{command,response,service,integration}
│   ├── domain/{model,event,acl,error}
│   └── infrastructure/{acl/impl,converter,id,lock,orm}
└── payment                  支付上下文；渠道是一个端口，目前的实现是模拟的
    ├── adapter/{controller,messaging,mcp}
    ├── application/{response,service,handler,integration}
    ├── domain/{model,event,acl,error}
    └── infrastructure/{acl/impl,channel,converter,id,orm}
```

`ArchitectureTest` 除了 DDK 的分层规则，还检查上下文之间互不引用：`order`、`inventory`、`payment` 三个包不能依赖彼此。`ModularityTest` 再让 Spring Modulith 检查一遍：它把四个顶层包（包括 `platform`）都当作模块，只允许引用别的模块顶层包里的类型，也不允许模块之间成环。绕道 `platform` 的依赖（例如 `platform` 里一个 `@Configuration` 拿订单的仓储装配出一个 Bean，再给库存用）能通过 `ArchitectureTest`，过不了这一项。这两项都只看代码之间的依赖，看不到表：库存写一个 `@TableName("t_order")` 的 PO 直接查订单的状态，不引用订单的任何类，它们都放行。所以 `ArchitectureTest` 还用 `ContextRules.tablesOwnedByOneContext` 检查每张表只由一个上下文映射；库存要用订单的数据，就订阅订单的事件，存进自己的表。`application/integration` 里是各上下文对外发出的消息（契约），`adapter/messaging` 里是消费方。订阅、分发、解析消息体都由 DDK 的事件 starter 完成，应用里没有一行和消息中间件打交道的代码。

## 用到了什么

| 做法 | 位置 |
|---|---|
| 聚合带子表：订单行随订单整体保存和加载，应用层看不到订单行表 | `OrderRepositoryImpl` 覆盖 `afterInsert`、`afterLoad`、`beforeRemove` |
| 值对象自我校验：金额、订单行 | `Money`、`OrderLine` |
| 端口与适配：订单只知道「下单那一刻的商品名称和单价」 | `ProductCatalog` 与 `ProductCatalogImpl` |
| 操作者上下文与审计字段：`create_by` 自动写入顾客 ID | `CustomerIdentity`、`OrderPO` |
| 乐观锁：过期的订单不能覆盖新的 | `OrderPO.version`，`OrderMysqlIntegrationTest` |
| 领域断言 | `OrderTest` |
| 在真实 MySQL 上验证迁移脚本与仓储 | `OrderMysqlIntegrationTest`，用 `DdkContainers.mysql()` |
| 预占与扣减分开：预占的货还在库里，支付后才出库 | `Stock` |
| 可重复执行：每个订单每个 SKU 一条预占记录，释放和扣减据此判断是否已经做过 | `StockReservation`，`(order_id, sku_id)` 唯一索引 |
| 一次锁多个聚合，按固定顺序加锁避免死锁 | `StockLockImpl` 调用 `AggregateLocks.executeAll` |
| 锁包住事务：先拿锁，再在锁里开启并提交事务 | `InventoryService` 用 `TransactionTemplate` |
| 不超卖：20 个订单同时抢 3 件库存，恰好 3 个成功 | `StockConcurrencyIntegrationTest`，真实的 MySQL 和 Redis |
| 领域事件翻译成对外契约，并和业务数据一起提交 | `OrderEventHandler`、`OrderPlacedMessage`（`@IntegrationEvent`） |
| 消费方只声明消费组、来源和消息体类型 | 三个上下文 `adapter/messaging` 下的八个 `IntegrationEventConsumer` |
| 消息乱序时自我纠正 | `OrderService.confirmStock`、`OrderService.markPaid` |
| 幂等消费，去重登记与业务修改同一个事务 | `InventoryService.reserveForOrder` 里的 `IdempotentConsumer` |
| 整条链路跑在真实中间件上 | `MallFlowIntegrationTest`，用 `DdkContainers` 的 MySQL、Redis、RocketMQ |
| 外部系统作为端口：领域只关心扣款是否成功，渠道按支付单标识去重 | `PaymentChannel` 与 `SimulatedPaymentChannel` |
| 付款与取消交叉时退款 | `PaymentService.cancelForOrder`，`PaymentApiTest` |
| 定时任务放在适配层并加锁，由架构测试检查 | `CloseExpiredOrdersJob`，`SCHEDULED_JOBS_MUST_BE_LOCKED` |
| 批量任务逐个处理，各自一个事务，一个失败不影响其他 | `OrderService.closeExpired` |
| 缓存放在端口的实现里，领域和应用层不知道有缓存；不存在的商品也缓存 | `ProductCatalogImpl` 上的 `@Cacheable` |
| 写操作在事务提交之后让缓存失效，而不是提交之前 | `InventoryService.locked` |
| 按缓存设定策略：很少变的开一级缓存，变化频繁的只用共享的二级缓存 | `application.yml` 里的 `ddk.cache.caches` |
| 接口文档按限界上下文分组 | `platform/ApiDocs` |
| 用例开放成 MCP 工具，放在适配层，由架构测试检查 | 三个上下文的 `adapter/mcp`，`MCP_TOOLS_MUST_RESIDE_IN_ADAPTER` |
| 一次请求引发的消息处理都在同一条链路上 | 事件 starter 的观测加链路 starter 的上下文传播，应用里没有相关代码 |
| 可观测性的上报用单独的 profile 打开 | `application-observability.yml`，`docker-compose.yml` 里的 `lgtm` |
| 读模型由写模型刷新而不是由事件逐个应用，可以重建 | `OrderSearchProjection`、`OrderEventHandler` 里的 `markDirty` |
| 读模型的存储藏在端口后面，关系库和 Elasticsearch 两个实现用配置切换 | `OrderSearchIndex`、`OrderSearchIndexImpl`、`ElasticsearchOrderSearchIndex` |
