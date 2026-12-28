# backup/
> L2 | Parent: ../../../../../../../../AGENTS.md

- `AutoBackup.kt` 按用户选的文件夹和间隔定时备份，只保留最近几份。自动备份不加密
- `BackupFormat.kt` 备份文件的结构、清单、密码加密和读取时的检查
- `Backups.kt` 汇集各模块写成备份、预览、恢复并撤销最近一次恢复
- `Sync.kt` 与文件夹或 WebDAV 同步。两边都改过时报告冲突，由用户选择

各模块的数据只通过它们自己的导出与导入读写。剪贴历史从不进入备份。

[PROTOCOL]: Update this header on change, then check AGENTS.md
