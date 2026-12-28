# 在线购物系统（软件工程实践一 · 第1组）

> 课程：软件工程实践（一）　|　团队规模：5 人　|　开发方式：Scrum 敏捷迭代
> 技术栈：Java 21、Spring Boot 3.3.4、Spring Data JPA、MySQL 8.0、Maven、JUnit 5 与 MockMvc、Docker、Caddy；阶段 4 接入 DeepSeek `deepseek-flash`；前端为原生 HTML / CSS / JavaScript 静态页
> 当前验收版本：`v0.5-iter5`（Agent+ 智能体接入，公网固定地址 `http://101.43.118.109`）

## 一、团队与角色

| 姓名 | 角色 | 主要职责 | GitHub 账号 |
| --- | --- | --- | --- |
| 陈星宇 | 组长 / 配置管理员 | 排期、会议、禅道、集成与发布、横切中间件、材料统筹 | [xych5q](https://github.com/xych5q) |
| 董嘉润 | 产品经理 PO | 需求订单优先级、用户故事、需求洽谈、售后与语料 | [jrdong666](https://github.com/jrdong666) |
| 王振涛 | 后端开发 | 交易与订单状态机、支付与购物车、接口设计统稿 | [Tao1122-del](https://github.com/Tao1122-del) |
| 林初俊 | 后端开发 | 商品与配送域、个性化领域服务、测试用例清单 | [Lotus0506](https://github.com/Lotus0506) |
| 嵇宇锋 | 前端开发 | 商品列表与详情、卖家后台页面、发布流水线 | [qfwl1](https://github.com/qfwl1) |

## 二、迭代计划

| 迭代 | 目标 | 评审与验收 |
| --- | --- | --- |
| 迭代 1 | 基线需求 MVP（单商品、排队、交易冻结、卖家后台） | 第 1 次评审 2026-10-08；成果验收 2026-10-22，tag `v0.1-iter1` |
| 迭代 2 | 挑战需求 A：商品管理升级与客户升级 | 第 2、3 次评审 2026-10-22、11-05；成果验收 11-10，tag `v0.2-iter2.1` |
| 迭代 3 | 挑战需求 B：商家批量取消、商品两态与订单五状态 | 第 4 次评审 2026-11-19；tag `v0.3-iter3` |
| 迭代 4 | 挑战需求 C：支付、配送、售后与个性化，DDD 落地 | 第 5、6 次评审 2026-12-03、12-17；tag `v0.4-iter4` |
| 迭代 5 | Agent+ 智能体接入：ACP 兼容四阶段、横切鉴权与幂等、DeepSeek 真实对话 | 第 5 次成果验收 2026-12-28，tag `v0.5-iter5` |
| 第 7 次项目验收 | 2026-12-31 期末验收答辩，15 分钟团队陈述与材料提交 | 最后一次评审，无后续需求迭代 |

口径：一个迭代对应一次需求升级，迭代终点为该需求的成果验收通过；评审是迭代过程中的演示汇报，不是迭代边界。迭代 1 至 4 的 tag、Release、归档页与镜像保持不动。

## 三、当前进度

迭代 5 已完成 Agent+ 四阶段接入与公网常开部署，课程平台商家接入登记为 `group-1`、商城名称「第1组·商城」，「测试连接」五项（商品 feed、购物车、结算、商家智能体、鉴权检查）全通过，并完成四阶段对话实测。

| 项 | 当前值 |
| --- | --- |
| 验收版本 | `v0.5-iter5`，发布包见 [Release v0.5-iter5](https://github.com/xych5q/online-shop/releases/tag/v0.5-iter5) |
| 四阶段接口 | `/.well-known/acp.json`、`/api/agent/feed`、`/carts`、`/checkout_sessions`、`/api/agent/chat` |
| 横切能力 | `Bearer` 鉴权、`API-Version: 2026-11-19`、`Idempotency-Key`、金额整数分、统一错误对象 |
| 模型 | DeepSeek `deepseek-flash`，`DEEPSEEK_API_KEY` 从环境变量注入，超时 10 秒 |
| 公网地址 | `http://101.43.118.109`（常开云服务器，见 `deploy/cloud/`） |
| 迭代 5 冒烟 | `bash test-cases/api-smoke-agent-iter5.sh` |

## 四、文档中心

过程文档以 [项目 Wiki](https://github.com/xych5q/online-shop/wiki) 为主，仓库 `docs/` 保留需求与测试原件。

- 需求：[需求规格说明书](https://github.com/xych5q/online-shop/wiki/需求规格说明书)（Wiki）｜ [docs/requirements](docs/requirements/)
- Agent+ 设计：[Agent+智能体架构升级-设计文档](https://github.com/xych5q/online-shop/wiki/Agent%2B%E6%99%BA%E8%83%BD%E4%BD%93%E6%9E%B6%E6%9E%84%E5%8D%87%E7%BA%A7-%E8%AE%BE%E8%AE%A1%E6%96%87%E6%A1%A3)（Wiki）｜ [接口设计v4（迭代4）](https://github.com/xych5q/online-shop/wiki/接口设计v4（迭代4）)
- 测试：[Agent+ 接口冒烟脚本](test-cases/api-smoke-agent-iter5.sh) ｜ [测试执行手册](https://github.com/xych5q/online-shop/wiki/测试执行手册)（Wiki）
- 构建与部署：[Wiki 构建与部署手册](https://github.com/xych5q/online-shop/wiki/构建与部署手册) ｜ [常开云服务器部署](deploy/cloud/README.md) ｜ 迭代 2 归档：[构建手册](build/构建手册.md)、[部署手册](deploy/部署手册.md)
- 成果验收：[阶段性成果验收](https://github.com/xych5q/online-shop/wiki/阶段性成果验收) ｜ [第5次成果验收](https://github.com/xych5q/online-shop/wiki/第5次成果验收)
- 协作规范：[CONTRIBUTING.md](CONTRIBUTING.md)

## 五、目录结构

```text
.
├── README.md                 仓库首页
├── CONTRIBUTING.md           协作规范（分支策略、提交与 PR 要求）
├── server/                   后端工程（Maven 单模块）
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/group1/onlineshop/
│       │   ├── controller/   业务控制器与 Agent 接口
│       │   ├── service/      交易、商品、支付、配送、售后、Agent 服务
│       │   ├── agent/        发现文档、Cart、chat、鉴权、幂等与统一错误
│       │   ├── domain/       DDD 聚合与领域服务
│       │   ├── dto/ entity/ repository/ exception/ config/
│       ├── main/resources/   application.yml、agent-corpus/、static/ 前端静态页
│       └── test/java/        JUnit 5 与 MockMvc 用例
├── build/                    构建脚本与构建手册
├── deploy/                   Dockerfile、compose、云部署配置（cloud/）与部署手册
├── test-cases/               用例清单、迭代冒烟脚本、后台演示与统一入口
└── docs/                     需求、设计、报告与汇报材料
    ├── requirements/         需求规格说明书、用户故事、用例表、流程图、问题库
    ├── design/               接口设计、前端页面说明、实现进度
    ├── reports/              阶段性评审报告与测试记录
    └── slides/               评审汇报材料与演示录屏
```

## 六、如何构建与运行

源码构建（Maven 工程在 `server/` 子目录，pom.xml 不在仓库根目录）：

```bash
cd server
mvn clean package                        # 构建，产出 target/online-shop.jar
mvn test                                 # 全量单元测试
java -jar target/online-shop.jar         # 运行，默认 8080 端口
```

接口冒烟（另开终端，需要至少一个在售且有余量的商品）：

```bash
BASE=http://localhost:8080 KEY='<AGENT_API_KEY>' bash test-cases/api-smoke-agent-iter5.sh
```

容器化部署（构建上下文是仓库根目录）：

```bash
docker build -f deploy/Dockerfile -t online-shop:0.5-iter5 .
docker run -d -p 8080:8080 online-shop:0.5-iter5
# 或直接拉取验收用镜像
docker pull ghcr.io/xych5q/online-shop:0.5-iter5
```

迭代 3 起生产、演示与测试库统一使用 MySQL 8.0，迭代 1 与 2 的 H2 库及旧数据保持归档不动。环境变量见 `server/src/main/resources/application.yml` 与 `deploy/cloud/.env.example`：`DB_URL`、`DB_USER`、`DB_PASSWORD`、`AGENT_API_KEY`、`AGENT_BASE_URL`（留空自动按 Host 推断）、`AGENT_IMAGE_BASE_URL`、`DEEPSEEK_API_KEY`。密钥从环境变量注入，不写进代码库。

常开云服务器的完整部署步骤与公网自检见 [deploy/cloud/README.md](deploy/cloud/README.md)。
