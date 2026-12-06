---
name: Bug 报告
about: 提交 Bug 帮助我们改进 OpenDroidChat
title: "[错误/Bug] "
labels: 'bug'
assignees: ''

---

<!-- 提交前请先搜索现有 Issue，确认不是重复问题，并把应用更新到最新版本再试一次。 -->

**提交前确认 / Before Submitting**

- [ ] 我已搜索现有 Issue，确认这不是重复问题 / I searched existing issues and this is not a duplicate
- [ ] 我已在最新版本（含 Nightly 构建）上复现过 / I reproduced this on the latest release (including Nightly)

**描述 Bug / Describe the Bug**
*清晰简洁地描述这个 Bug 是什么。/ A clear and concise description of what the bug is.*

**复现步骤 / To Reproduce**
1.
2.
3.

*稳定复现还是偶发？/ Consistently or intermittently?*

**预期行为 / Expected Behavior**
*清晰简洁地描述你期望发生的事情。/ A clear and concise description of what you expected to happen.*

**实际行为 / Actual Behavior**
*实际发生了什么，和预期差在哪里。/ What actually happened instead.*

**截图或录屏 / Screenshots or Screen Recording**
*直接拖入图片或视频即可；涉及对话内容请自行打码。/ Drag images or videos here. Please redact conversation content.*

---

**设备环境 / Environment**

- 设备型号 Device model：*[例如 24117RK2CC]*
- Android 版本 Android version：*[例如 16]*
- 应用版本 App version：*[例如 Stable-1.16 / Beta-1.12(24) / nightly-251207]*
  *（Nightly 构建的包名带 `.nightly` 后缀，可与正式版共存）/ (Nightly builds use a `.nightly` package suffix and can coexist with the stable app.)*
- 安装方式 Installation method：*[Releases 下载 / 自行构建 / Nightly Actions 产物]*
- 界面语言 App language：*[跟随系统 / 简体中文 / 繁體中文 / English]*

**模型配置 / Model Setup**

- 模型实例名称 Model instance：*[例如 DeepSeek v4.1 Flash]*
- 自定义 Base URL：*是 / 否（是的话请填写脱敏后的地址）/ Yes / No (redacted URL if yes)*
- 思考模式 Thinking：*开 / 关 On / Off*
- MCP 工具调用 MCP tools：*开 / 关 On / Off*
- 附件类型 Attachments：*无 / 图片 / 文本或代码文件 / None / Image / Text or code file*

**API 提供商 / API Provider**
*（如果与 API 调用**相关**才需要选择）/ (Select only if **relevant** to the API call)*

- [ ] OpenAI / Azure OpenAI
- [ ] Google Gemini（OpenAI 兼容端点 / OpenAI-compatible endpoint）
- [ ] DeepSeek
- [ ] Dashscope（阿里云百炼 / Aliyun Bailian）
- [ ] 自定义 OpenAI 兼容 API / Custom OpenAI-compatible API
- [ ] 与 API 无关 / Not API related

**日志 / Logs**
*崩溃、闪退、请求报错请尽量附上日志：/ For crashes or request errors, please attach logs:*

```bash
# 连接设备后执行，抓取最近的错误日志
adb logcat -d -t 500 '*:E'
# 或只看本应用相关
adb logcat -d | grep -i "opendroidchat\|AndroidRuntime"
```

> [!CAUTION]
> 请勿粘贴 **API Key**、完整对话内容或其他可识别个人身份的信息。
> Do not paste **API keys**, full conversations, or personally identifying information.

**其他上下文 / Additional Context**
*如果有需要补充的上下文，请在此处描述。/ Add any other context about the problem here.*
