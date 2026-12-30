# 汐语输入法 Xiyu Keyboard 官网维护

本站使用原生 HTML 和 CSS。页面在 `docs/`，中文位于根目录，英文和日文分别位于 `en/` 和 `ja/`。每种语言包含首页、下载、安装和常见问题。GitHub Pages 从 `main` 的 `/docs` 自动发布，无需打包。

## 本地预览

在仓库根目录执行以下命令，然后打开浏览器中的 `http://127.0.0.1:8080/`。仅供本机预览。

```bash
python3 -m http.server 8080 --bind 127.0.0.1 --directory docs
```

## 发布与收录

1. [官网](https://drinkwatersmore.github.io/Xiyu-Keyboard/)使用 GitHub Pages 的 [Deploy from a branch](https://docs.github.com/en/pages/getting-started-with-github-pages/configuring-a-publishing-source-for-your-github-pages-site)。仓库名、网址和所有站内绝对地址的大小写应保持一致。
2. 旧版官网入口由[账号主页仓库](https://github.com/drinkwatersmore/drinkwatersmore.github.io)的 `docs/xiyu/` 维护。路径变化时，保留 12 个页面与同语种页面的对应关系。不要重新创建名为 `xiyu` 的仓库，以免切断原仓库及 APK 地址的跳转。
3. 在 Google Search Console 和 Bing Webmaster Tools 添加 `https://drinkwatersmore.github.io/Xiyu-Keyboard/` 网址前缀。HTML 标签验证时，将 `docs/index.html` 的 `google-site-verification` 和 `msvalidate.01` 注释换成各平台提供的标签，部署后再验证。不要填写访问令牌或私钥。
4. 向站长平台提交[站点地图](https://drinkwatersmore.github.io/Xiyu-Keyboard/sitemap.xml)。爬虫读取的是[主机根目录规则](https://drinkwatersmore.github.io/robots.txt)。项目中的 `robots.txt` 只保留项目路径和地图信息，迁移网址时两处一起检查。
5. `llms.txt` 是可选索引。搜索、引用和推荐取决于各服务的收录规则与查询内容。

## 更新检查

- 同步核对三份 README、[版本说明模板](releases/TEMPLATE.md)、下载地址、字节数、哈希及许可。当前 Release 文案见 [本版记录](releases/v0.0.2.md)。
- 同步修改三语 HTML 的可见正文、标题、描述、社交分享元数据、JSON-LD 与 `llms.txt`。FAQ 的问答应与可见文本逐项相同。保留各页自身的 canonical、对应语言同类页面的 hreflang 和中文 x-default。
- 更改页面路径时同步修改 sitemap 和所有相对链接。无脚本模式下检查手机与桌面，验证页面、图片和直链，抽查安装步骤。旧版附件及标签保留原地址。
