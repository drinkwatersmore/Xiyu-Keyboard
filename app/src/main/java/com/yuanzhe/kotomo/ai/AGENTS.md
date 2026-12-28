# ai/
> L2 | Parent: ../../../../../../../../AGENTS.md

写作助手、翻译和语音纠错。默认在本机运行，用户接入在线模型后可以换成它。候选栏不用这里的任何模型。

- `AiActivity.kt` 写作助手的前台页面。GenAI 只服务前台应用
- `AiHandoff.kt` 键盘与前台页面之间的内存交接，不落盘
- `GenAi.kt` Writer 接口、动作与失败种类，以及经 AICore 使用 Gemini Nano 的写作器
- `LocalLlm.kt` llama.cpp 的 JNI 包装，一次只跑一个请求。LocalWriter 独占
- `LocalWriter.kt` 用离线模型校对和改写。模型由各写作器共用，页面关闭时释放
- `RemoteChat.kt` 在线模型的唯一出口，兼容 OpenAI 对话接口。失败带原因（地址解析和连接初始化也是），只有服务自己的报错带原文。ApiKeyStore 用密钥库加密保存密钥
- `RemotePreset.kt` 解开私人构建里用密码封存的在线模型配置
- `RemoteWriter.kt` 用在线模型校对和改写，提示词与离线模型相同
- `Translation.kt` ML Kit 本机翻译：猜语言、下载、翻译、删除模型
- `VoiceFix.kt` 语音纠错的提问、取舍和改写位置，只算不发送
- `WritingModel.kt` 离线写作模型的下载、校验与删除
- `WritingPrompt.kt` 写作的提示词、长度上限和答案清理

[PROTOCOL]: Update this header on change, then check AGENTS.md
