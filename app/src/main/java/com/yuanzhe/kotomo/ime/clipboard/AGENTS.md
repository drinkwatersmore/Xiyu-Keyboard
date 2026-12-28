# clipboard/
> L2 | Parent: ../AGENTS.md

- `ClipboardHistory.kt` 记录、分类、加密保存和清理剪贴历史。敏感内容和用户排除的应用不记录
- `ClipboardPanel.kt` 键盘里的剪贴面板。经典是等高的两列表，潮汐是高低错落、上下粘连的水滴
- `QuickPaste.kt` 刚复制的内容在候选栏上停留一段时间。只决定何时出现并画出它，粘贴由输入法服务执行
- `VerificationCodes.kt` 从文本里找出可能的验证码并打分

界面文件依赖 `ime/` 的 PanelParts 和 PanelGlass。历史与验证码不依赖界面，由主机测试覆盖。

[PROTOCOL]: Update this header on change, then check AGENTS.md
