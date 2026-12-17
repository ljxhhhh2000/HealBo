# Healbo 登录升级 Web UI 回归

从仓库根目录运行以下命令。需要本机 Chrome、Docker Compose 和已安装的前端依赖。

```powershell
pwsh -File infra/run-login-regression.ps1
```

入口为本次运行创建独立的 Compose 项目、数据卷和模拟账号，并在结束时清理。默认从当前工作树构建镜像。已有对应版本的本地镜像时可加 `-UseCachedImages`。端口冲突时可用 `-WebPort` 和 `-ApiPort` 指定回环端口。

`-Phase Fast` 执行常规流程，`-Phase Timing` 执行实际时间边界，`-Phase Restart` 验证后端重启。全量执行会使用真实 10 分钟限流和 30 分钟会话窗口，最长等待约 31 分钟，并在这些测试结束后重启隔离后端。

每个阶段在 `.superpowers/login-upgrade-regression/<运行编号>/<阶段>` 输出 HTML、JSON 及失败的截图、视频、Trace。用例标题保留原始编号。探索清单在 `frontend/tests/explore/login-upgrade-exploration.json`。

浏览器执行登录、注册、设置、管理员操作及预约动作。夹具通过正常接口独立准备合成患者、管理员和号源，退出准备过程中产生的患者会话。测试关闭独立浏览器上下文，Compose 清理本轮数据。不同测试使用独立的邮箱和手机号。失败产物包含本轮模拟信息，保存在忽略目录。
