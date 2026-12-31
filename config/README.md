# config/ — 应用配置

本目录保存应用运行配置与配置模板，当前为空骨架。

- 工具链强制要求位于仓库根的配置（如 `package.json`、`tsconfig.json`、`pom.xml`）保留在根目录，不放入本目录。
- 环境无关的默认配置或模板放这里；环境差异通过环境变量或 `config/<purpose>.<env>.<ext>` 表达。
- 示例文件使用 `.example` / `.template` 后缀；真实 `.env`、密钥、token 与生产凭据**绝不入库**。
- 新增或修改配置时，同步更新 `.env.example`（如适用）与 `harness/env.md`，并运行相应验证。
- 所选技术栈确定后，在本文件补充具体的配置清单与加载方式。
