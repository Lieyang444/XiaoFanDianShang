# src/ — 应用源代码

本目录保存 XiaoFanDianShang 的全部应用源代码，当前为空骨架，尚未选定语言与框架。

- 按业务领域建立子目录（`src/<domain>/...`），把会一起变化的代码放在一起。
- 在用户批准实现型 OpenSpec change 之前，不在此目录写入业务代码。
- 目录、命名、测试镜像与依赖边界遵循 `docs/project-structure.md`。
- 首个实现型 change 必须同时把所选技术栈的 lint / test / build 接入 `scripts/check.mjs`。
