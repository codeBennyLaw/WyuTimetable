# 乘方科技教务系统 API 文档

> 非官方文档。本文件基于对五邑大学教务系统（`jxgl.wyu.edu.cn`）实际请求的抓包记录（HAR）与逆向整理而成，用于客户端与教务系统对接的开发维护。接口为厂商私有协议，**不保证稳定**，随教务系统版本升级可能变化；调用前请以实际抓包为准。

## 目录

- [1. 系统拓扑与认证模型](#1-系统拓扑与认证模型)
- [2. 通用约定](#2-通用约定)
- [3. 认证接口](#3-认证接口)
- [4. 桌面端接口（/new/）](#4-桌面端接口new)
  - [4.1 菜单与桌面日历](#41-菜单与桌面日历)
  - [4.2 课表](#42-课表)
  - [4.3 成绩](#43-成绩)
  - [4.4 考试 / 考级 / 创新学分](#44-考试--考级--创新学分)
  - [4.5 通知](#45-通知)
  - [4.6 学籍](#46-学籍)
  - [4.7 学习计划与培养方案](#47-学习计划与培养方案)
  - [4.8 选课（xsxk）](#48-选课xsxk)
  - [4.9 评教 / 体测 / 请假](#49-评教--体测--请假)
  - [4.10 成绩更正（转换成绩）](#410-成绩更正转换成绩)
  - [4.11 文件下载 / 上传](#411-文件下载--上传)
- [5. 移动端接口（/dev-api/appapi/）](#5-移动端接口dev-api-appapi)
- [6. 出入校 / 场馆预约（ehall qljfwapp）](#6-出入校--场馆预约ehall-qljfwapp)
- [7. 附录：常用字段字典](#7-附录常用字段字典)

---

## 1. 系统拓扑与认证模型

```
浏览器 / 客户端
      │
      ▼
authserver.wyu.edu.cn  ──CAS 统一身份认证（登录页、验证码、票据下发）
      │  ST 票据
      ▼
jxgl.wyu.edu.cn        ──乘方科技教务系统（教学业务，/new/ 桌面端 + /dev-api/appapi/ 移动端）
      │
      ▼
ehall.wyu.edu.cn       ──一站式服务大厅（/qljfwapp/ 出入校、场馆预约等流程应用）
```

- **桌面端**：CAS 登录后通过 Cookie 会话访问 `jxgl.wyu.edu.cn/new/...`。
- **移动端**：桌面会话基础上通过 `getIstoken` / `ssologin` 换取 `token`，后续请求携带 `token` 请求头访问 `/dev-api/appapi/...`。
- **ehall 应用**：用同一 CAS 账号登录 ehall，访问子系统 `index.do` 建立应用会话后调用流程/数据接口。

认证链的每一个环节都是 Cookie 与票据的接力，任何一环过期都需从登录页重新开始。

---

## 2. 通用约定

### 2.1 Base URL

| 系统 | 地址 |
|---|---|
| 统一身份认证 | `https://authserver.wyu.edu.cn` |
| 教务系统（桌面端） | `https://jxgl.wyu.edu.cn` |
| 教务系统（移动端） | `https://jxgl.wyu.edu.cn/dev-api/appapi` |
| 一站式大厅 | `https://ehall.wyu.edu.cn` |

### 2.2 浏览器请求头模板

教务系统对请求头敏感，推荐至少携带：

```
User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36
Accept: application/json, text/javascript, */*; q=0.01
Accept-Language: zh-CN,zh;q=0.9,en;q=0.8
X-Requested-With: XMLHttpRequest
Origin: https://jxgl.wyu.edu.cn
```

- 多数数据接口（`Datas` 系列）要求 `Referer` 为对应功能页面 URL，缺失或错误会被拒绝。
- 移动端接口需要 `Content-Type: application/json;charset=UTF-8` 与 `token` 请求头。
- ehall 接口需要 `Referer: https://ehall.wyu.edu.cn/qljfwapp/sys/lwWiseduCgyy/index.do` 与 `Origin: https://ehall.wyu.edu.cn`。

### 2.3 会话失效特征（SESSION_EXPIRED）

任意一项命中即视为会话失效，需要重新走登录流程：

- HTTP 状态码 `401` / `403`
- 响应体包含 `login-form` 或 `统一身份认证`（跳回登录页）
- JSON 响应 `code == -401`

### 2.4 WAF 拦截特征

任意一项命中即视为 IP 被封禁，应停止请求并冷却（实测冷却窗口 300 秒）：

- 响应体包含关键词：`禁止访问`、`防火墙`、`blocked`、`access denied`、`请求被拦截`
- HTTP `403` / `502` / `503` 且响应长度 < 200 字节
- 页面 `<title>` 含 `禁止` / `拦截` / `blocked`

### 2.5 账号冻结 / 锁定文案

登录失败时从响应页提取（不要盲目重试，会加重冻结）：

- `预计解冻时间：YYYY-MM-DD HH:MM:SS` —— 账号临时冻结
- `账号已锁定` —— 账号被锁定
- 含 `验证码` / `captcha` —— 需要验证码登录

### 2.6 请求节奏

- 同一用户相邻请求建议随机间隔 `0.55 ~ 1.0 秒`（实测安全区间）。
- 选课/预约等高峰期接口勿并发直连，全局串行限速。
- 评教提交等写操作遇 `404` 直接报错，不要重试（避免触发 WAF）。

---

## 3. 认证接口

### 3.1 登录页获取（GET /authserver/login）

```
GET https://authserver.wyu.edu.cn/authserver/login?service=<urlencoded 目标服务地址>
```

从返回 HTML 中提取两个字段：

| 字段 | 提取方式 |
|---|---|
| `pwdEncryptSalt` | `<input id="pwdEncryptSalt" value="...">`，登录密码加密密钥 |
| `execution` | `<input name="execution" value="...">`，缺失时兜底 `e1s1` |

### 3.2 密码加密算法（AES-128-CBC）

```
明文 = 64 位随机字符(字符集: ABCD...wxyz 2345678) + 真实密码
key  = pwdEncryptSalt 的 UTF-8 字节
iv   = 16 位随机字符(同字符集) 的 UTF-8 字节
密文 = AES-CBC 加密(明文, PKCS7 padding)
提交 = base64(密文)
```

### 3.3 登录提交（POST /authserver/login）

```
POST https://authserver.wyu.edu.cn/authserver/login?service=<urlencoded>
Content-Type: application/x-www-form-urlencoded
Referer: <登录页 URL>
```

表单字段：

| 字段 | 说明 |
|---|---|
| `username` | 学号 / 工号 |
| `password` | 按 3.2 加密后的密文 |
| `cllt` | `userNameLogin` |
| `dllt` | `generalLogin` |
| `lt` | 空字符串 |
| `execution` | 3.1 提取的值 |
| `_eventId` | `submit` |
| `rmShown` | `1` |
| `captcha` | 可选，验证码登录时填写（见 3.5） |

**成功判定**：HTTP `302`，且 `Location` 非空；跟随重定向后响应不应再出现 `login-form` / `pwdEncryptSalt`（否则视为会话未建立）。失败时按 2.5 识别具体原因。

### 3.4 验证码图片（GET /authserver/getCaptcha.htl）

```
GET https://authserver.wyu.edu.cn/authserver/getCaptcha.htl?<毫秒时间戳>
```

- 返回 JPEG 图片（`Content-Type: image/jpeg`）。
- **必须先 GET 一次登录页**再请求验证码，验证码与当前会话 Cookie 绑定。
- 保存会话 Cookie 与验证码的关联，登录提交时携带同一 Cookie 与 `captcha` 字段。
- 验证码有效期约 180 秒。

### 3.5 教务系统会话建立（GET /new/ssoLogin）

登录提交 302 的 `Location` 即教务系统票据回调地址，跟随重定向即完成教务会话建立：

```
GET https://jxgl.wyu.edu.cn/new/ssoLogin?ticket=ST-xxxx
```

建立后设置 `Referer: https://jxgl.wyu.edu.cn/new/welcome.page`，可先访问 `GET /new/welcome.page` 验证会话（页面中 `userName: 'xxx'` 可用于提取姓名）。

### 3.6 会话校验（GET /new/desktop/getMenu）

见 [4.1 菜单](#41-菜单与桌面日历)，`code == -401` 表示会话失效。

### 3.7 移动端 token 获取

移动端接口不能直接用桌面会话 Cookie，需要额外换取 token：

**第一步：取 CAS 票据（service 指向 /app/）**

```
GET https://authserver.wyu.edu.cn/authserver/login?service=https%3A%2F%2Fjxgl.wyu.edu.cn%2Fapp%2F
（allow_redirects=false）
从 Location 的 query 中取 ticket=ST-xxx
```

**第二步：尝试直接获取（GET /dev-api/appapi/getIstoken）**

```
GET https://jxgl.wyu.edu.cn/dev-api/appapi/getIstoken
```

若已存在 app 上下文，直接返回 `{"data": {"token": "..."}}` 或 `{"data": {"user": {"token": "..."}}}`。

**第三步：票据换 token（POST /dev-api/appapi/ssologin）**

```
POST https://jxgl.wyu.edu.cn/dev-api/appapi/ssologin
Content-Type: application/json;charset=UTF-8

{
  "ticket": "ST-xxx",
  "service": "https://jxgl.wyu.edu.cn/app/",
  "serverUrlPrefix": "https://authserver.wyu.edu.cn/authserver/serviceValidate",
  "wxCode": null,
  "appId": null
}
```

成功后 token 保存到会话，后续移动端请求头携带 `token`。

### 3.8 ehall 登录

```
GET https://authserver.wyu.edu.cn/authserver/login?service=<urlencoded ehall 登录地址>
```

其中 ehall 登录地址为：

```
https://ehall.wyu.edu.cn/login?portalService=https%3A%2F%2Fehall.wyu.edu.cn%2Findex.html%23%2F
```

提交方式同 3.3（同一表单），成功后跟随重定向，要求最终 URL 含 `ehall.wyu.edu.cn`。随后必须建立两个子系统会话（关键步骤，缺一不可）：

```
GET https://ehall.wyu.edu.cn/qljfwapp/sys/lwWiseduCgyy/index.do          （预约应用）
GET https://ehall.wyu.edu.cn/qljfwapp/sys/emapflow/tasks/startFlow.do   （流程引擎）
```

---

## 4. 桌面端接口（/new/）

> 以下接口均使用教务会话 Cookie；除注明外，数据接口 `Content-Type: application/x-www-form-urlencoded; charset=UTF-8` 并带 `X-Requested-With: XMLHttpRequest`。

### 4.1 菜单与桌面日历

#### 4.1.1 获取菜单结构

```
POST https://jxgl.wyu.edu.cn/new/desktop/getMenu
```

响应：

```json
{ "code": 0, "data": [ ... 菜单树 ... ], "message": "" }
```

`code == -401` 表示会话失效。该接口同时用于会话校验（见 3.6）。

#### 4.1.2 桌面日历（按日期课表）

```
POST https://jxgl.wyu.edu.cn/new/desktop/getCalendar
Referer: https://jxgl.wyu.edu.cn/new/desktop

d1=2026-09-01 00:00:00
d2=2026-09-02 00:00:00
```

响应为日历事件列表（可能含选课阶段等非课程事件，需过滤，见 4.2 过滤规则），行字段含 `qsrq`/`jsrq`（起止日期）、`kcmc`（课程名称）等。

### 4.2 课表

#### 4.2.1 周日期映射（学期周次 → 具体日期）

```
POST https://jxgl.wyu.edu.cn/new/xlxx/getDatesOfWeek

xnxqdm=202601
zc=5
```

响应：

```json
[
  { "xqmc": "1", "rq": "2026-09-01" },
  { "xqmc": "2", "rq": "2026-09-02" },
  ...
  { "xqmc": "7", "rq": "2026-09-07" }
]
```

`xqmc` 1-7 对应周一至周日。

#### 4.2.2 个人课表（周视图）

先访问页面建立上下文：

```
GET https://jxgl.wyu.edu.cn/new/student/xsgrkb/week.page?xnxqdm=202601&zc=5
```

再取数据：

```
POST https://jxgl.wyu.edu.cn/new/student/xsgrkb/getCalendarWeekDatas
Referer: <week.page 的完整 URL>

xnxqdm=202601
zc=5
d1=2026-09-06 00:00:00
d2=2026-09-13 00:00:00
```

参数说明：

| 参数 | 说明 |
|---|---|
| `xnxqdm` | 学期代码（如 `202601`） |
| `zc` | 学期周次 |
| `d1` / `d2` | FullCalendar 日历可视窗口（`YYYY-MM-DD HH:MM:SS`），不传则由服务端按周日期补齐 |

响应：`{ "code": 0, "data": [ ... 课程行 ... ] }`，`code < 0` 为失败。

课程行常用字段：

| 字段 | 含义 |
|---|---|
| `kcmc` | 课程名称 |
| `xq` | 星期几（1-7） |
| `jcdm` / `jcdm2` | 节次代码 |
| `jxcdmc` / `zdjxcdmc` | 教学场地名称 |
| `teaxms` / `teaxm` | 教师姓名 |
| `qssj` / `jssj` | 起止时间 |
| `qsrq` / `jsrq` | 起止日期 |

**过滤规则**：丢弃名含 `预选阶段`/`选课阶段`/`选课开始`/`选课结束`/`选课时间`/`报名阶段`/`退补选阶段` 的日历通知；且课程行必须至少含一个排课字段（`xq`/`jcdm`/`jcdm2`/`jxcdmc`/`zdjxcdmc`/`teaxms`/`teaxm`/`jssj`）。

### 4.3 成绩

#### 4.3.1 课程成绩

先访问页面：

```
GET https://jxgl.wyu.edu.cn/new/student/xskccj/main.page
```

再取数据：

```
GET https://jxgl.wyu.edu.cn/new/student/xskccj/kccjDatas?xnxqdm=&source=kccjlist&primarySort=cjdm desc&page=1&rows=500
```

响应 `{ "rows": [...], "total": n }`。成绩行常用字段：

| 字段 | 含义 |
|---|---|
| `kcrwdm` / `kcdm` | 课程任务代码 / 课程代码 |
| `kcmc` | 课程名称 |
| `xnxqdm` | 学期 |
| `zcj` | 总成绩（可能是百分制数字或 优秀/良好/中等/及格/不及格 五级制） |
| `zcjfs` | 总成绩分制 |
| `cjjd` | 绩点 |
| `cjdm` | 成绩代码（用于查询成绩分析单，见 4.3.2） |
| `kcflmc` / `kcdlmc` | 课程分类名称 / 课程类别名称 |
| `xf` | 学分 |
| `wpj` | 是否未评教（`1` = 未评教，成绩缺失） |

绩点换算规则（本地计算）：百分制 `(分数 - 50) / 10`，上限 5.0 下限 0；五级制 优秀=4.5 / 良好=3.5 / 中等=2.5 / 及格=1.5 / 不及格、不合格=0.0；60 分以下 0。

#### 4.3.2 成绩分析单（HTML 页面）

```
GET https://jxgl.wyu.edu.cn/new/student/xskccj/kccjfxd.page?cjdm=<成绩代码>
Referer: https://jxgl.wyu.edu.cn/new/student/xskccj/kcjList.page
```

返回 HTML，含标题 `成绩分析单` 与一个表格（类型 / 名称 / 总人数 / 排名），通常 2 行：课程级 + 教学班级级。需用 HTML 解析提取。该接口建议加缓存（实测 TTL 5 分钟）避免频繁请求。

### 4.4 考试 / 考级 / 创新学分

#### 4.4.1 考试安排

```
POST https://jxgl.wyu.edu.cn/new/student/xsksrw/paginateXsksrw
```

无参数，直接返回 `{ "rows": [...], "total": n }`。

#### 4.4.2 考级成绩

```
POST https://jxgl.wyu.edu.cn/new/student/xskjcj/datas
```

无参数，直接返回 JSON。

#### 4.4.3 创新学分

先访问页面，再取数据：

```
GET  https://jxgl.wyu.edu.cn/new/student/xscxxf/main.page
POST https://jxgl.wyu.edu.cn/new/student/xscxxf/datas

page=1&rows=100&sort=sbxfdm&order=asc
```

### 4.5 通知

#### 4.5.1 未读计数

```
GET https://jxgl.wyu.edu.cn/new/notice/countNotice?_=<毫秒时间戳>
Referer: https://jxgl.wyu.edu.cn/new/welcome.page
```

响应：

```json
{
  "code": 0,
  "data": { "todo": 0, "read": 3, "notread": 2, "did": 0 },
  "message": ""
}
```

#### 4.5.2 未读通知列表

```
POST https://jxgl.wyu.edu.cn/new/notice/getNotRead
Referer: https://jxgl.wyu.edu.cn/new/welcome.page

page=1&rows=2000
```

响应 `{ "data": ..., "rows": [...], "total": n }`。通知行字段：

| 字段 | 含义 |
|---|---|
| `id` | 通知 ID（用于已读/清空操作） |
| `cjsj` | 创建时间 |
| `mode` / `type` | 通知类型 |
| `account` | 接收账号 |
| `isread` | 是否已读 |
| `msg` | 消息内容（JSON 字符串，需二次解析；解析失败取原文） |
| `lcdm` / `bs` | 流程代码 / 标识 |

#### 4.5.3 标记已读 / 清空

```
POST https://jxgl.wyu.edu.cn/new/notice/doRead      （或 doClear）
Referer: https://jxgl.wyu.edu.cn/new/notice/notice.page

ids=<逗号分隔的通知 ID，空表示全部>
type=1        （1-4 的类别值）
```

响应 `{ "code": 0, "message": "" }`；`code == -401` 为会话失效。`ids` 单个 ID 必须为纯数字，最多 2000 个。

### 4.6 学籍

#### 4.6.1 学籍信息（HTML 解析）

```
GET https://jxgl.wyu.edu.cn/new/student/xjkpxx/edit.page
```

返回 HTML 表单页，解析规则：

- 抓所有 `<input id="..." value="...">` 与 `<input name="..." value="...">` 字段（实测 57+ 个字段，如 `xm` 姓名、`xh` 学号、`xb` 性别、`csrq` 出生日期、`mz` 民族、`jg` 籍贯等）
- 抓 `<select name="..."><option selected>` 选中项文本
- 抓 `<input type="radio" checked>` 选中项
- 学号在页面以 `<label>` 形式展示（`学号：<label>xxx</label>`），需单独提取
- 姓名字段缺失时可从 `GET /new/welcome.page` 的 `userName: 'xxx'` 兜底

#### 4.6.2 家庭成员

```
GET  https://jxgl.wyu.edu.cn/new/student/xjkpxx
POST https://jxgl.wyu.edu.cn/new/student/xjkpxx/jtcyxxDatas

sort=jtcydm&order=asc
```

响应 `{ "rows": [...], "total": n }`。

#### 4.6.3 在线人数

```
POST https://jxgl.wyu.edu.cn/new/login/getOnlineMembers
```

响应 `{ "data": <在线人数> }`。

### 4.7 学习计划与培养方案

#### 4.7.1 计划列表（培养方案 + 个人计划）

```
GET  https://jxgl.wyu.edu.cn/new/student/xsjxjh/main.page
POST https://jxgl.wyu.edu.cn/new/student/xsjxjh/xsjxjhDatas

page=1&rows=100&sort=jxjhbh&order=asc
```

#### 4.7.2 计划内课程

```
GET  https://jxgl.wyu.edu.cn/new/student/xsjxjh/jxjhkc.page?jxjhdm=<计划代码>
POST https://jxgl.wyu.edu.cn/new/student/xsjxjh/xsjxjhkcDatas?jxjhdm=<计划代码>

primarySort=+rwdm+asc&page=1&rows=200&sort=kkxqmc1&order=asc
```

#### 4.7.3 计划 vs 培养方案对比

```
GET  https://jxgl.wyu.edu.cn/new/student/xsjxjh/compare.page?jxjhdm=<计划代码>
POST https://jxgl.wyu.edu.cn/new/student/xsjxjh/jhkcCompareDatas

jxjhdm=<计划代码>&mbdm=<目标代码>&mblx=jh&primarySort=+trwdm+asc+&page=1&rows=200&sort=trwdm&order=asc
```

### 4.8 选课（xsxk）

> 选课接口是独立的 SPA 应用，调用数据接口前必须完成一次「页面引导」建立上下文（同一会话同一 `xklxdm` 只需一次）：

```
GET  https://jxgl.wyu.edu.cn/new/student/xsxk/                          （选课入口总览）
GET  https://jxgl.wyu.edu.cn/xsxk.html?xklxdm=<类型代码>&bp=/&mode=list&schoolKey=WYU_
GET  https://jxgl.wyu.edu.cn/xsxklistview.html?v=<毫秒时间戳>            （列表片段，Referer 为 xsxk.html）
```

其中 `schoolKey=WYU_` 为学校标识；`xklxdm` 常见值如 `02`（选课类型代码）。

以下数据接口统一请求头：

```
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
X-Requested-With: XMLHttpRequest
Referer: https://jxgl.wyu.edu.cn/xsxk.html?xklxdm=<xklxdm>&bp=/&mode=list&schoolKey=WYU_
```

#### 4.8.1 选课配置

```
POST https://jxgl.wyu.edu.cn/new/student/xsxk/xklx/<xklxdm>/config
（空表单）
```

#### 4.8.2 可选课程（分页 + 搜索）

```
POST https://jxgl.wyu.edu.cn/new/student/xsxk/xklx/<xklxdm>/kxkc

page=1&rows=50&sort=kcrwdm&order=asc
searchKey=<字段名>&searchValue=<关键字>     （可选）
```

#### 4.8.3 已选课程

```
POST https://jxgl.wyu.edu.cn/new/student/xsxk/xklx/<xklxdm>/yxkc

sort=kcrwdm&order=asc
```

#### 4.8.4 选课

```
POST https://jxgl.wyu.edu.cn/new/student/xsxk/xklx/<xklxdm>/add

kcrwdm=<课程任务代码>
kcmc=<课程名称>
qz=-1
hlct=0
```

#### 4.8.5 退选

```
POST https://jxgl.wyu.edu.cn/new/student/xsxk/xklx/<xklxdm>/cancel

jxbdm=<教学班代码>
kcrwdm=<课程任务代码>
kcmc=<课程名称>
```

#### 4.8.6 教学日历（HTML 解析，只读不选课）

```
GET https://jxgl.wyu.edu.cn/new/student/xsxk/jxrl?xnxqdm=<学期>&kcrwdm=<课程任务代码>
Referer: <xsxk.html 地址>
```

响应 HTML 内嵌 `data: [...]` 数组（定位方式：`data:` 起始到 `,columns:` 前），每行字段：

| 字段 | 含义 |
|---|---|
| `zc` | 周次（支持 `3-5`、`09,10` 等区间写法） |
| `xq` | 星期 |
| `jcdm2` / `jcdm` | 节次 |
| `qssj` / `jssj` | 开始 / 结束时间 |
| `zdjxcdmc` | 场地 |
| `teaxms` / `teaxm` | 教师 |

### 4.9 评教 / 体测 / 请假

#### 4.9.1 评教列表

```
GET  https://jxgl.wyu.edu.cn/new/student/teapj
POST https://jxgl.wyu.edu.cn/new/student/teapj/pjDatas

xnxqdm=<学期>&primarySort=+kcrwdm+asc&page=1&rows=100&sort=jkrq&order=asc
```

#### 4.9.2 提交评教

```
POST https://jxgl.wyu.edu.cn/new/student/teapj/pjSave
（表单数据为评教问卷内容）
```

注意：接口返回 `404` 表示评教接口已变更，直接报错不重试。

#### 4.9.3 体测成绩

```
GET  https://jxgl.wyu.edu.cn/new/student/xstccj
POST https://jxgl.wyu.edu.cn/new/student/xstccj/datas

page=1&rows=100&sort=xnxqdm&order=asc
```

#### 4.9.4 请假

列表：

```
GET  https://jxgl.wyu.edu.cn/new/student/xsqjsq
POST https://jxgl.wyu.edu.cn/new/student/xsqjsq/datas

page=1&rows=100&sort=k501.cjsj&order=desc
```

新增（参数为请假表单字段，含 `pk` 等上下文参数）：

```
POST https://jxgl.wyu.edu.cn/new/student/xsqjsq/add
（请假表单参数）
```

删除：

```
POST https://jxgl.wyu.edu.cn/new/student/xsqjsq/delete

action=2&pk=<请假记录 ID>
```

附件下载（请假附件）：

```
GET https://jxgl.wyu.edu.cn/new/download?filename=<文件路径>
```

### 4.10 成绩更正（转换成绩）

> 用于读取「课程转换」后的成绩（含未评教按 0 分处理的场景）。

```
GET  https://jxgl.wyu.edu.cn/new/student/xscjzgx/xncjzgx.page
POST https://jxgl.wyu.edu.cn/new/student/xscjzgx/xncjList

xnxqdm=<学期>&page=1&rows=200&sort=cjsj&order=asc
```

响应行注意事项：

- 行内**不含** `xnxqdm` / `cjjd` 字段，需按请求学期自行注入
- `zcj` 缺失或空字符串表示该行未出成绩（未评教），应按 0 分计入 GPA；`zcj == 0` 视为有效
- 未评教学科不在本接口返回中时，按 0 分处理

### 4.11 文件下载 / 上传

#### 4.11.1 上传

```
POST https://jxgl.wyu.edu.cn/new/upload/upload?ext=jpg,gif,png,bmp,jpeg,pdf,zip,rar
Content-Type: multipart/form-data; boundary=----<随机>

表单字段：id=WU_FILE_0, name=<文件名>, type=<MIME>, lastModifiedDate=(空), size=<字节数>
文件字段：file (filename=<文件名>, Content-Type=<MIME>)
```

返回 JSON（含文件路径，用于请假附件等场景）。

#### 4.11.2 下载

```
GET https://jxgl.wyu.edu.cn/new/download?filename=<文件路径>
```

返回文件二进制内容。

---

## 5. 移动端接口（/dev-api/appapi/）

统一约定：

```
Base: https://jxgl.wyu.edu.cn/dev-api/appapi
请求头: Content-Type: application/json;charset=UTF-8
       token: <3.7 获取的移动端 token>
       X-Requested-With: XMLHttpRequest
会话失效: 响应 code 为 401 或 -401
```

### 5.1 绩点（GPA）

```
POST https://jxgl.wyu.edu.cn/dev-api/appapi/Studentcj/cjjdDatas

{ "ckfs": "1", "ckjh": "01" }
```

`ckfs`：`1` = 按学期、`2` = 按学年、`3` = 按总评。

### 5.2 加权成绩

```
POST https://jxgl.wyu.edu.cn/dev-api/appapi/Studentcj/cjxfcjDatas

{ "ckfs": "1", "ckjh": "01" }
```

`ckfs` 取值同 5.1。

### 5.3 学分分布（按课程类别）

```
POST https://jxgl.wyu.edu.cn/dev-api/appapi/Studentcj/kcdlxfDatas

{}
```

### 5.4 学分分布（按修读方式）

```
POST https://jxgl.wyu.edu.cn/dev-api/appapi/Studentcj/xdfsxfDatas

{}
```

### 5.5 学业情况（培养进度）

```
GET https://jxgl.wyu.edu.cn/dev-api/appapi/Studentxxqk/xxqkdatas
```

### 5.6 触发学业计算（服务端）

```
GET https://jxgl.wyu.edu.cn/dev-api/appapi/Studentxxqk/calculate
```

---

## 6. 出入校 / 场馆预约（ehall qljfwapp）

> 以体育场馆预约应用（`lwWiseduCgyy`）为例，出入校申请等流程应用结构相同。

数据接口统一格式：

```
POST https://ehall.wyu.edu.cn/qljfwapp/sys/lwWiseduCgyy/modules/<path>
Referer: https://ehall.wyu.edu.cn/qljfwapp/sys/lwWiseduCgyy/index.do
Origin: https://ehall.wyu.edu.cn
Accept: application/json, text/javascript, */*; q=0.01
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
X-Requested-With: XMLHttpRequest
```

会话要求：3.8 的 ehall 登录 + 两个子系统会话。响应 `Content-Type` 为 `text/html` 或状态码 `401`（URL 含 `login`）即会话失效，需重新登录。

**节流**：与教务系统共用 1 秒全局队列，勿并发。

### 6.1 应用配置

```
POST .../modules/application/initSettingData.do
（空表单）
```

### 6.2 可预约场馆（开放房间）

```
POST .../modules/application/getOpeningRoom.do

BEGIN=2026-09-01&END=2026-09-08&pageSize=100&pageNumber=1
querySetting=[{"name":"HYSLX","caption":"场馆类型","linkOpt":"AND","builderList":"cbl_m_List","builder":"m_value_equal","value":"<类型代码>","value_display":"<类型代码>"}]   （可选，按类型过滤）
```

响应结构：`{ "datas": { "getOpeningRoom": { "rows": [...] } } }`，行字段含 `HYSLX`（场馆类型代码）、`HYSLX_DISPLAY`（类型名称）等（其余字段为场馆信息，以实际响应为准）。

### 6.3 场馆可用时段

```
POST .../modules/application/getSjdByRoom.do

applyDate=2026-09-01&roomId=<场馆 ID>
```

响应为时段列表（数组），每个元素为时段标识。

### 6.4 预约资格校验

```
POST .../modules/application/checkCanApply.do

YYRXM=<姓名>
YYLX=001
YYLX_DISPLAY=
YYRQ=<预约日期 YYYY-MM-DD>
SYSJ=<时段>
SYRS=1
LXDH=000
HYSLX=<类型代码>
HYSMC=<场馆名称>
BIZ_WID=<场馆 ID>
WID=<场馆 ID>
XGH=<学号>
VERIFICATION=<校验串>
```

响应 `{ "data": { "canApply": true/false, "msg": "..." } }`。预约提交前必须校验一次，`canApply=false` 时读取 `msg` 作为失败原因（典型业务文案：`来晚了一步`、`已被预约`、`不符合预约条件`、`无法预约`、`已满`、`该时段可能已被预约`）。

### 6.5 提交预约（流程发起）

```
POST https://ehall.wyu.edu.cn/qljfwapp/sys/emapflow/tasks/startFlow.do
Referer: https://ehall.wyu.edu.cn/qljfwapp/sys/lwWiseduCgyy/index.do

formData=<URL 编码后的 JSON 字符串，包含 6.4 全部字段>
id=start
sendMessage=true
commandType=start
execute=do_start
name=提交
commandEvent=com.wisedu.emap.lwWiseduCgyy.service.Impl.ApplyCheckFlowService
url=/sys/emapflow/tasks/startFlow.do
buttonType=success
taskId=
defKey=lwWiseduCgyy.MainFlow
```

响应 `{ "succeed": true/false, "error": "..." }`。

**VERIFICATION 生成算法**（提交与校验共用）：

```
raw = 学号 + YYRQ + URL编码(SYSJ) + BIZ_WID + "_WISEDU_" + 毫秒时间戳
VERIFICATION = base64(raw)
```

### 6.6 我的预约列表

```
POST .../modules/myApplication/getMyAppointmentListData.do

pageSize=10&pageNumber=1
```

### 6.7 取消预约

```
POST .../modules/myApplication/T_WISEDU_CGYY_YY_SAVE.do

WID=<预约 ID>
QXYY=<取消原因，如：用户主动取消>
QXSJ=<当前时间 YYYY-MM-DD HH:MM:SS>
SYZT=003
PAY_STATUS=CG_QX
```

---

## 7. 附录：常用字段字典

| 字段 | 含义 |
|---|---|
| `xnxqdm` | 学期代码，格式 `YYYYSS`（如 `202601` = 2026 学年第 1 学期） |
| `zc` | 学期周次（1 起） |
| `d1` / `d2` | 日历窗口起止（`YYYY-MM-DD HH:MM:SS`） |
| `kcrwdm` | 课程任务代码（选课、成绩的唯一键） |
| `kcdm` / `kcbh` / `kch` | 课程代码变体 |
| `kcmc` | 课程名称 |
| `jxbdm` | 教学班代码 |
| `cjdm` | 成绩代码（成绩分析单查询键） |
| `zcj` / `zcjfs` | 总成绩 / 分制 |
| `cjjd` | 绩点 |
| `xf` | 学分 |
| `kcflmc` / `kcdlmc` | 课程分类 / 课程类别名称 |
| `wpj` | 未评教标记（`1` = 未评教） |
| `jcdm` / `jcdm2` | 节次代码（如 `09,10`） |
| `xq` / `xqmc` | 星期几（`1`-`7`，周一至周日） |
| `qssj` / `jssj` | 开始 / 结束时间 |
| `qsrq` / `jsrq` | 开始 / 结束日期 |
| `jxcdmc` / `zdjxcdmc` | 教学场地名称 |
| `teaxms` / `teaxm` | 教师姓名 |
| `jxjhdm` | 教学计划（学习计划）代码 |
| `mbdm` | 培养方案（目标）代码 |
| `xklxdm` | 选课类型代码（如 `02`） |
| `xqmc` | 通知/周日期映射中的星期（`1`-`7`） |

---

## 许可证

MIT License。本文档为社区逆向整理成果，与乘方科技及五邑大学无关，使用风险自负。
