## 变更说明

- 关联 Issue：`Closes #<issue-number>`（如适用）
- 改动摘要：

## 影响范围

- [ ] `app/`（Android 客户端）
- [ ] `release-tools/`（清单与分发校验）
- [ ] `campus_service/`（同校清单后端）
- [ ] `design/site-433/`（官网 / 使用指南 / 审核台）
- [ ] `docs/`（文档 / ADR）

## 验证方式

请列出实际执行并通过的命令（未测项请明确注明）：

- [ ] `.\scripts\gradle.ps1` 或 `./gradlew verifyCampus --console=plain`
- [ ] `python -B -m unittest discover -s campus_service -v`（如改动后端）
- [ ] `design/site-433` 构建与 Playwright 回归（如改动官网）

## 自检清单

- [ ] 术语与文案符合 `GLOSSARY.md` 与 `CODING_STANDARDS.md`
- [ ] 遵守隐私与离线边界：无未授权外发、不把 API Key / 个人数据写入日志或仓库
- [ ] 若改动 Room 表结构，已导出对应版本 Schema JSON 并补充迁移测试
- [ ] 仓库中未混入 keystore、密钥、私有设备地址、服务器配置或个人备份文件
