# 0.6 大词典和自定义词库

## 词形统计

用 `python3 tools/inventory.py` 解析 MLX1 与两份 MLX2，按同一语言的输出文字去重。计入冷僻词、专名、活用、异体写法，既不代表基础词条数，也不代表这些词全部进入前十。网络和个人数据不在统计内。

| 数据 | 中文不同输出 | 日语含汉字且至少两个字符的不同输出 | 英文不同输出 |
|---|---:|---:|---:|
| 主索引 | 137,462 | 8,349 | 62,222 |
| 加内置词典 | 407,150 | 658,528 | 62,222 |
| 再加载独立中文扩展 | 2,025,747 | 658,528 | 62,222 |

两个大文件只读映射，按起始两字节定位后对读音二分查询。日语包从 Mozc 开源数据中处理 1,281,963 行，得到 996,338 个读音与词形组合。忽略无法编码的读音、单字符输出和纯原样读音，合并重复词性，依据代价和词类生成打分。没有引入 Mozc 的连接矩阵、转换器、用户词典和学习历史。中文包由 jieba 多字词编译，拼音使用短语和单字默认读音。多音字、名字及新词读音需要校正。

## 可选中文扩展

解压独立的扩展包，校验随附的 SHA256SUMS，把 `extra.mlex` 放到 App 的私有目录，在工作线程用 `Mitsu.loadDictionary(file)` 挂载。每次新建引擎需要重挂。C++ 也可以直接把该文件放在资源目录，构造时自动读入。该包带原始数据及独立许可，需另行评估是否适用于自己的分发方式。基础 AAR 无需它。只使用可信来源，文件挂载期间不要截断和覆写。更新请写新文件、原子替换，再调用同路径加载。完整性校验失败会保留上一个映射。一个实例最多同时挂载 12 个文件，含内置的两个。

## 自有词表

以 UTF-8 文字保存。每行是读音、文字、可选的权重，以制表符分隔。中文用无声调拼音，ü 写 v。日语用平假名或片假名。英文用纯字母检索键。每包一个语种，权重推荐 160 至 210，默认 200。当前大词典只提供完整读音查找和句内转换，简拼及联想使用主索引。不得把不受信任的远程文件直接当作模型加载。日常变化的小词表建议走 MTH1。

```sh
python3 tools/pack.py tsv Z custom.mlex custom.tsv
python3 tools/pack.py tsv J japanese.mlex japanese.tsv
python3 tools/pack.py tsv E english.mlex english.tsv
```

## 从上游原料重建

使用 Python 3.10 以上。在项目根目录准备如下文件，正常运行无需重新下载。

- [Mozc 词典](https://github.com/google/mozc/tree/83e3c2bc7dd937cdfaeefc12dffce68a1e4a58bb/src/data/dictionary_oss) 的十个主文件放到 `sources/mozc/`。本次 master 归档 SHA-256 为 `30c0c568b79a0516401827fb5d72861caf097b6c15c26644ca974a5026c15050`。以上游 Git 提交和文件内容为准。
- [jieba 0.42.1](https://pypi.org/project/jieba/0.42.1/) 的源归档 SHA-256 为 `055ca12f62674fafed09427f176506079bc135638a14e23e25be909131928db2`，将 jieba/dict.txt 解压到 `sources/dict.txt`。
- [pypinyin 0.55.0](https://pypi.org/project/pypinyin/0.55.0/) 的 py2.py3-none-any.whl SHA-256 为 `d53b1e8ad2cdb815fb2cb604ed3123372f5a28c6f447571244aca36fc62a286f`。保存原 wheel，无需安装。

```sh
python3 tools/pack.py mozc J assets/ja.mlex sources/mozc/dictionary0?.txt
python3 tools/pack.py jieba Z assets/zh.mlex sources/pypinyin*.whl sources/dict.txt
python3 tools/build_readings.py sources/pypinyin*.whl sources/mozc/dictionary0?.txt
(cd assets && sha256sum lex.bin rank.bin sentence.bin context.bin zh.mlex ja.mlex readings.tsv >mitsu.sha256)
```

`make assets` 负责训练小模型及重建主索引，保留已编译大词典和反查表。开源来源的说明和许可在 notices 下。自定义词典、远程词表与用户历史各自隔离。
