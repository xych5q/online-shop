# 常开云服务器部署（迭代 5 验收）

本目录是在线购物系统第 5 次成果验收实际采用的公网部署方案，用一台常开云服务器替代成员本机内网穿透，使课程平台登记地址固定、不依赖任何人的电脑开机。

## 拓扑

| 组件 | 形态 | 监听 | 说明 |
| --- | --- | --- | --- |
| MySQL 8.0 | Docker 容器 `shop-mysql` | 仅 `127.0.0.1:3306` | 数据卷 `mysql_data` 持久化，参数按 2 核 2G 调优 |
| 应用 `online-shop-0.5-iter5.jar` | systemd 服务 `shop-app` | 仅 `127.0.0.1:8080` | `-Xms256m -Xmx512m`；取自 Release `v0.5-iter5`，不在服务器上编译 |
| Caddy 2 | Docker 容器 `shop-caddy`（host 网络） | `80` / `443` | 80 直接反代到本机 8080；443 为自签证书备用，不触发 Let's Encrypt |

课程平台商家接入登记统一使用 `http://<PUBLIC_IP>`。内地未备案纯 IP 走 80 端口未被拦截；平台拒绝自签证书，因此不走 443。若后续换用已备案固定域名，可仅改 Caddyfile 启用自动 HTTPS 与 `AGENT_IMAGE_BASE_URL` 前缀，不必改应用代码。

## 使用步骤

1. 准备 Ubuntu 24.04 云服务器，安全组放行 `22`、`80`、`443`（不放 `3306`），安装 Docker 与 Compose 插件、OpenJDK 21。
2. 从 GitHub Release `v0.5-iter5` 下载 `online-shop-0.5-iter5.jar`，重命名为 `app.jar` 放到本目录；将 `.env.example` 复制为 `.env` 并填写 `PUBLIC_IP`、`DB_PASSWORD`、`DEEPSEEK_API_KEY`。
3. 执行 `bash deploy-selfsigned.sh`：生成 `.env` 与自签证书（若尚无）、启动 MySQL、安装并启用 `shop-app.service`、启动 Caddy、探测应用就绪。
4. 空库需登录 `admin / seller123` 发布演示商品（含图片），使 feed 返回真实在售商品。
5. 在课程平台「商家接入」页登记 `http://<PUBLIC_IP>/api/agent/feed`、`/carts`、`/checkout_sessions`、`/api/agent/chat` 与 `AGENT_API_KEY`，点「测试连接」并「提交接入」。

## 环境变量

见 `.env.example`。`AGENT_BASE_URL` 留空即可，发现文档与 Cart 端点按请求 `Host`、`X-Forwarded-Proto` 自动推断公网地址；`AGENT_IMAGE_BASE_URL` 决定 feed 中商品图片的公网前缀；`DEEPSEEK_API_KEY` 仅在服务器 `.env` 保存，不进代码库。

## 自检

```bash
curl http://<PUBLIC_IP>/.well-known/acp.json
curl -H 'Authorization: Bearer <AGENT_API_KEY>' -H 'API-Version: 2026-11-19' \
  'http://<PUBLIC_IP>/api/agent/feed?page=1&size=50'
```

首次发布若返回空商品列表，先完成第 4 步；未带 key 访问 feed 应返回 401。接口契约与四阶段用法见 `test-cases/api-smoke-agent-iter5.sh`。
