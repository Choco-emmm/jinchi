# 同校清单服务

在仓库根目录用 Python 3.10+ 运行。只依赖标准库。测试在本机回环地址使用临时数据库和内存收件箱，无需 SMTP 配置，不向外发信。

```powershell
python -B -m unittest discover -s campus_service -v
python -B campus_service/server.py --database campus_service/campus.sqlite3
```

默认监听 `127.0.0.1:8787`。发信使用隐式 TLS，在进程环境中提供 `SMTP_HOST`、`SMTP_PORT`（默认 465）、`SMTP_SENDER`、`SMTP_USER` 和 `SMTP_PASSWORD`。未配置时发码返回 503。不要提交邮箱凭据、运行数据库或日志。

应用构建通过 Gradle 属性 `-PcampusListServiceUrl=https://example.org/v1` 配置同校清单 API 根地址，默认留空。应用更新和个人备份不经过此服务。服务只适合本地开发，未部署。对外提供服务前需使用 HTTPS 反向代理、请求大小和速率限制、访问控制与数据备份策略。不要把请求体或授权头写入日志。

## 协议

各接口接收 UTF-8 JSON 对象，使用 POST。成功返回 200 和 JSON 对象，失败返回非 2xx 与 `{"error":"..."}`。受限接口在 `Authorization` 中传 `Bearer <token>`。服务以会话确定当前作者，忽略请求体中的身份声明。

| 路径 | 请求字段 | 结果 |
| --- | --- | --- |
| `/v1/auth/code` | email | 向该邮箱发送验证码，返回空对象 |
| `/v1/auth/login` | email, code | 验证后注册或登录，返回 id、nickname、token |
| `/v1/auth/me` | 受限，空对象 | id、nickname |
| `/v1/auth/rename` | 受限，nickname | 更新后的 id、nickname |
| `/v1/auth/logout` | 会话，空对象 | 撤销该会话，返回空对象 |

验证码 10 分钟有效，每个邮箱每分钟最多重发一次，错 5 次或服务重启后需重新申请。会话 30 天有效，退出时本机清除令牌，离线退出无法撤销服务器上的会话。登录邮箱不作署名。作者资料只返回公开昵称与不含邮箱的标识。
