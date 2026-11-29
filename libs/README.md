# libs/

编译期依赖放这里，**不会**提交到仓库（体积太大，`libs/*.jar` 已在 `.gitignore` 里）。

克隆仓库后需要手动放一个文件：

| 文件名 | 说明 |
| --- | --- |
| `mtr.jar` | Minecraft Transit Railway **3.2.2 for Forge 1.20.1**（`MTR-forge-1.20.1-3.2.2-hotfix-2.jar`，约 76 MB），改名为 `mtr.jar` 放进来 |

来源：MTR 的 CurseForge / Modrinth 发布页，下载 Forge 1.20.1 版本。

`build.gradle` 里的引用：

```groovy
implementation files('libs/mtr.jar')
```

换 MTR 版本时直接替换这个文件即可，不需要改构建脚本。
