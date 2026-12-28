# 商品 feed 真实性与库存自测清单 · 迭代 5

> 第 1 组 · 2026-12-24　|　编制：林初俊（L5-4）　|　接收：陈星宇（C5-2，做阶段 1 验收证据）
> 依据：设计文档 v1.2 §3.2、附录 B T3/T4/T7；操作手册 v1.1 阶段 1、阶段 3；个人工作手册 L5-1~L5-4。
> 范围：`GET /api/agent/feed` 字段真实性、筛选分页、变体/定制标注；L5-3 库存直扣与回补边界。

---

## 一、核对口径

- feed 是数据库的**只读投影**：不硬编码商品、不补造字段；映射实现只有 `AgentFeedService`。
- 只返回 `status = ON_SALE AND stock > 0` 的商品；下架、售罄不出现，`total` 只计符合条件的商品。
- `price` 为整数「分」；`images` 只能是公网 `https://` 地址；`attributes` 无属性返回 `{}` 不为 null；时间为 ISO 8601 UTC。
- 核对方式：同一条商品在 MySQL `product` / `category` / `product_image` 的值，与 feed JSON 对应字段逐项比对，**不相等即不通过**。

### 1.1 逐字段核对表

| feed 字段 | 真实性要求 | 数据库来源 | 转换规则 | 自动化用例（`AgentFeedApiTest`） | 当前状态 |
|---|---|---|---|---|---|
| `id` | 全局唯一，结算可引用 | `product.id` | `"P-" + product.id` | `默认分页与字段映射`、`变体商品独立id与属性` | ✅ 单测 + 本地实测 |
| `name` | 与 Web 商品名一致 | `product.name` | 原样 | `默认分页与字段映射` | ✅ 单测 + 本地实测 |
| `price` | 整数分，不虚报 | `product.price`（元） | `×100` 后 `HALF_UP` 取整 | `默认分页与字段映射`（89.00 → 8900） | ✅ 单测 + 本地实测 |
| `stock` | 等于当前真实库存 | `product.stock` | 原样；null 按 0；只输出 `stock > 0` | `只返回在售且有库存的商品` | ✅ 单测 + 本地实测 |
| `category` | 真实类别名 | `product.category_id` → `category.name` | 取类别名；缺失回退「未分类」 | `默认分页与字段映射` | ✅ 单测 + 本地实测 |
| `description` | 来自商品描述与富文本，不编造 | `product.description` + `rich_description` | 去 HTML 标签后合并；全空回退 `name`；定制商品（名称含「定制」、描述含「需回 Web 端下单」或属性 `定制=是`）保证含「需回 Web 端下单」 | `默认分页与字段映射`、`定制商品标注需回Web端下单`、`名称含定制也标注需回Web端下单` | ✅ 单测 + 本地实测 |
| `attributes` | 来自描述里的「键：值」 | `description` / `rich_description` | 中文键值对解析；无值返回 `{}`；定制商品（判定同上）加 `下单方式=需回 Web 端下单` | `默认分页与字段映射`、`变体商品独立id与属性`、`定制商品标注需回Web端下单`、`名称含定制也标注需回Web端下单` | ✅ 单测 + 本地实测 |
| `images` | 公网可达 `https://`，不用内网/相对地址 | `product_image`（sortOrder asc, id asc）→ 回退 `product.image` | 绝对 `https://` 原样；否则拼 `AGENT_IMAGE_BASE_URL`；两者皆无则不输出 | `默认分页与字段映射`、`图片回退旧单图字段` | ⚠️ 单测通过；**公网前缀待 J5-3** |
| `created_at` | 真实创建时间，UTC | `product.created_at` | 转 UTC ISO 8601 带 `Z` | `默认分页与字段映射` | ✅ 单测 + 本地实测 |
| `updated_at` | 真实更新时间，UTC | `product.updated_at`，空回退 `created_at` | 同上 | `默认分页与字段映射` | ✅ 单测 + 本地实测 |
| 顶层 `page/size/total/products` | 分页真实 | 查询结果 | `page` 默认 1、`size` 默认 50（≤100） | `分页与倒序`、`超末页返回空列表` | ✅ 单测 + 本地实测 |
| 筛选 | 只返在售且 `stock>0` | `product.status/stock` | 查询条件过滤 | `只返回在售且有库存的商品` | ✅ 单测 + 本地实测 |
| 鉴权/版本 | 401 / 400 错误对象 | C5-1 中间件 | Bearer + `API-Version: 2026-11-19` | `未带Bearer被拒`、`缺少版本头被拒` | ✅ 单测 + 本地实测 |
| 分页异常（T3） | 400 `INVALID_PARAMS`，`param` 指对 | 参数校验 | 非整数、`page<1`、`size<1`、`size>100` 拒绝 | `分页参数非法被拒` | ✅ 单测 + 本地实测 |

> 接口地址：`GET /api/agent/feed?page=1&size=50`；请求头 `Authorization: Bearer <AGENT_API_KEY>`、`API-Version: 2026-11-19`。文档不写任何真实 key。

---

## 二、本地实测记录（2026-12-24）

环境：本地 MySQL 新建验证库 `onlineshop_l5_check`（`ddl-auto=update`）；`mvn -q -DskipTests package` 后以 `SERVER_PORT=18080` 启动 jar；`AGENT_API_KEY` 用本地临时值、`AGENT_IMAGE_BASE_URL` 未配置；三件商品通过卖家后台正式接口（`POST /api/seller/categories`、`POST /api/seller/products`）录入，非直接改库。
**说明：这是本地验证库，不是 12-30 演示环境；演示环境按第三节同表录入后要复跑并把结果填进本节。**

### 2.1 数据库 vs feed 对照（feed `total=3`）

| feed id | 商品名 | DB 价格（元） | feed `price` | DB `stock` | feed `stock` | DB 类别 | feed `category` | `attributes` | 定制标注 | 结论 |
|---|---|---|---|---|---|---|---|---|---|---|
| `P-1` | 不锈钢保温杯 500ml 黑色 | 89.00 | 8900 | 5 | 5 | 水具 | 水具 | 颜色=黑色；容量=500ml；材质=316不锈钢；保温时长=12小时 | — | ✅ 一致 |
| `P-2` | 不锈钢保温杯 500ml 白色 | 99.00 | 9900 | 1 | 1 | 水具 | 水具 | 颜色=白色；容量=500ml；材质=316不锈钢；保温时长=12小时 | — | ✅ 一致 |
| `P-3` | 陶瓷马克杯 350ml（定制刻字） | 39.00 | 3900 | 3 | 3 | 水具 | 水具 | 材质=陶瓷；容量=350ml；定制=是；下单方式=需回 Web 端下单 | description 含「需回 Web 端下单」 | ✅ 一致 |

时间字段实测：`product.created_at = 2026-12-24 11:01:07.131626`（服务器时区 Asia/Shanghai）→ feed `created_at = 2026-12-24T03:01:07.131626Z`，换算一致；`updated_at` 同规则。

### 2.2 库存改动实时反映到 feed

| 操作（卖家后台接口） | 接口响应 | feed 结果 |
|---|---|---|
| `PUT /api/seller/products/2/stock` 将白色保温杯库存调为 0 | `{"ok":true,"id":2,"stock":0,"status":"off_shelf"}` | `total` 由 3 → 2，只剩 `P-3`、`P-1`；白色不出现 ✅ |
| 再把库存调回 1 | `{"ok":true,"id":2,"stock":1,"status":"on_sale"}` | `total` 恢复 3，`P-2` 的 `stock=1` 重新出现 ✅ |

### 2.3 鉴权、版本与分页实测响应

| 请求 | HTTP | 响应要点 |
|---|---|---|
| 不带 `Authorization` | 401 | `{"type":"invalid_request","code":"UNAUTHORIZED","message":"Bearer token 无效或缺失","param":"$.headers.Authorization"}` |
| 不带 `API-Version` | 400 | `code=INVALID_PARAMS`，`param=$.headers.API-Version` |
| `?page=0` | 400 | `code=INVALID_PARAMS`，`param=$.page`，`message=page 必须为大于等于 1 的整数` |
| `?size=101` | 400 | `code=INVALID_PARAMS`，`param=$.size`，`message=size 必须为 1~100 的整数` |
| `?page=99&size=2` | 200 | `{"page":99,"size":2,"total":3,"products":[]}`（超末页 total 保留） |
| `?page=1&size=2` | 200 | `total=3`，返回 `P-3`、`P-2`（按 `created_at desc, id desc`） |

### 2.4 自动化测试

- `AgentFeedApiTest`：**11/11 通过**（`未带Bearer被拒`、`缺少版本头被拒`、`默认分页与字段映射`、`只返回在售且有库存的商品`、`分页参数非法被拒`、`超末页返回空列表`、`分页与倒序`、`图片回退旧单图字段`、`变体商品独立id与属性`、`定制商品标注需回Web端下单`、`名称含定制也标注需回Web端下单`）。
- 命令：`DB_PASSWORD=*** mvn -Dtest=AgentFeedApiTest test`（测试库 `onlineshop_test`，`create-drop`）。

---

## 三、L5-2 变体 / 定制样例商品录入表（演示环境用）

变体拆成**独立 Product 行**：各自 id、价格、库存；`description` 用中文「键：值」写规格，feed 自动解析为 `attributes`；定制商品在 `description` 写「需回 Web 端下单」或 `定制：是`。即使描述未写标记，商品名称含「定制」时 feed 也会自动在 `description`/`attributes` 标注「需回 Web 端下单」（2026-12-26 补）。

| 商品名 | 二级类别 | 价格 | 库存 | `description` | `richDescription` | 说明 |
|---|---|---|---|---|---|---|
| 不锈钢保温杯 500ml 黑色 | 水具 | 89.00 | 5 | `颜色：黑色；容量：500ml；材质：316不锈钢；保温时长：12小时` | `<p>316不锈钢内胆，保温12小时，旋盖防漏设计，适合通勤与户外携带。</p>` | 与白色同款不同色，各自独立 id/价格/库存 |
| 不锈钢保温杯 500ml 白色 | 水具 | 99.00 | 1 | `颜色：白色；容量：500ml；材质：316不锈钢；保温时长：12小时` | `<p>316不锈钢内胆，保温12小时，旋盖防漏设计，适合通勤与户外携带。</p>` | 库存 1 件，真实标出 |
| 陶瓷马克杯 350ml（定制刻字） | 水具 | 39.00 | 3 | `材质：陶瓷；容量：350ml；定制：是；支持刻字（8字以内，加3天工期）；需回 Web 端下单` | `<p>陶瓷杯身，支持免费刻字 8 字以内，定制订单工期增加 3 天。</p>` | 定制商品照常进 feed；`attributes` 自动加 `下单方式=需回 Web 端下单` |

> 图片：本地验证时未上传图片且未配置 `AGENT_IMAGE_BASE_URL`，所以 feed `images` 为 `[]`。演示环境需在 J5-3 给出公网图片前缀后，通过卖家后台上传真实商品图并复验 `images` 全部为公网 `https://` 地址；不编造图片链接。

---

## 四、库存直扣 / 回补自测（L5-3）

### 4.1 已由自动化验证（`AgentStockServiceTest`，9/9 通过）

| 用例 | 覆盖点 | 结论 |
|---|---|---|
| `单商品直扣并写成交流水` | 扣减数 = 请求数，写 `stock_log`（成交扣减） | ✅ |
| `扣到零自动下架` | 库存扣至 0 → `OFF_SHELF`、`SOLD_OUT` | ✅ |
| `库存不足抛结构化异常` | `STOCK_NOT_ENOUGH` 带 `lineIndex/productId/available/requested` | ✅ |
| `多商品部分缺货整体失败` | 全部校验通过才扣，失败整单不动；`lineIndex` 为原始 `lines` 下标 | ✅ |
| `商品不存在抛结构化异常` | `PRODUCT_NOT_FOUND` 404 | ✅ |
| `已下架商品不可扣` | 视为不可售 | ✅ |
| `两线程并发只成功一笔` | 悲观锁按 `productId` 升序 | ✅ |
| `售罄商品补货恢复在售` | `restoreForAgent` 回补后恢复在售（G7） | ✅ |
| `手动下架商品回补不自动上架` | 只恢复库存，不改手动下架状态 | ✅ |

### 4.2 商品与库存联调自测步骤（W5-2 合入后逐条勾）

- [ ] `complete` 成功后查 `product.stock`：扣减数 = 订单数量，且立刻重新 `GET /api/agent/feed` 看到 `stock` 同步减少。
- [ ] 多商品部分缺货：`complete` 返回 `409 STOCK_NOT_ENOUGH`，所有商品库存都**未变化**，session 仍 `in_progress` 可复用。
- [ ] 取消订单 / 24 小时超时：走现有 `OrderService.cancelOrder` 回补库存；`restoreForAgent` 为备用入口，不重复回补。
- [ ] 幂等重放 / 换 key 重复 `complete` 不会重复扣库存（W5-2 幂等缓存 + 唯一约束）。
- [ ] 发货阶段不动库存（库存已在 `complete` 时直扣，无预占字段）。

---

## 五、待办与需确认（交 C5-2）

1. **公网图片（依赖 J5-3）**：`AGENT_IMAGE_BASE_URL` 与真实商品图就绪后，复验 feed `images` 全为公网 `https://`、非 localhost/内网地址；同时确认无图商品返回 `images: []` 是否可接受（设计文档 T7 要求 `images` 必须填写）。
2. **演示库数据**：按第三节在演示环境录入（或核对已有商品并补齐 `description` 规格键值与定制标注）；录入后复跑第二节并填真实结果。
3. **排序键**：当前 `created_at desc, id desc`，请 C5-2 确认平台无额外排序要求。
4. **W5-2 联调**：`complete` 调 `ProductService.deductForAgent(List<StockLine>)` 后按 4.2 勾验，再补端到端证据。

> 结论：字段真实性、筛选、分页异常、变体/定制标注已由单测 + 本地实测验证；**公网图片**与**complete 端到端扣减**尚未完成，不写成已验证。
