# 爱库存（aikucun）开放平台对接规格

> 本文档由对接前逆向爱库存开放平台文档站（https://open.aikucun.com/ ）整理，所有签名规则均经官方在线签名工具 `/aiop/sign/getSign` 多组样本 **100% 验证**。
> 字段以实时接口文档为准，拉取方法见文末「附录：文档站数据接口」。

## 1. 网关与环境

| 环境 | 网关地址 |
| --- | --- |
| 生产 | `https://openapi.aikucun.com/route/rest` |
| 沙箱 | `https://openapi-stable.akucun.com/route/rest`（注意沙箱域名少一个 i，是 `akucun`） |

- 请求方式：`POST`，`Content-Type: application/json`（图片上传为 `multipart/form-data`）。
- 所有公共参数放在 **URL query string**；业务参数放在 **JSON body**（图片上传除外）。

## 2. 公共参数（query）

| 参数 | 说明 |
| --- | --- |
| `appid` | 爱库存分配给品牌方的应用 ID |
| `noncestr` | 随机字符串（每次请求唯一） |
| `timestamp` | 时间戳，**秒级**（10 位） |
| `version` | 固定 `1.0` |
| `format` | 固定 `json` |
| `interfaceName` | 接口名，如 `aikucun.item.addProduct` |
| `accessToken` | 访问令牌；**自研应用非必填，ISV 服务商应用必填** |
| `sign` | 签名（见第 3 节） |

## 3. 签名算法（已验证）

算法：SHA1，输出 40 位小写 hex。

### 3.1 构造待签名参数集合

把下面这些参数放进一个 Map：
1. 公共参数：`appid`、`format=json`、`interfaceName`、`noncestr`、`timestamp`、`version`；
2. 授权令牌 `accessToken`（如果有）；
3. **GET 请求**：query 中的所有业务参数，顶层 `key=value` 逐个拍平加入；
4. **POST JSON 请求**：把**整个请求体 JSON 字符串**作为一个名为 **`body`** 的参数加入（值 = 最终发送的 JSON 原文，不要二次编码、不要拍平字段）；
5. **`appsecret`**：以 `appsecret=<密钥>` 加入集合。

### 3.2 排序拼接

- 对 Map 的所有 key 按 ASCII 字典序升序排序；
- 用 `key=value` 形式、`&` 连接成一整行字符串（空字符串值的参数不要加入；POST 的 body 即使是 `{}` 也要加入）。

### 3.3 签名与发送

- `sign = SHA1(待签名串)`，40 位小写 hex；
- 把 `sign` 加到 **URL query**；
- **`appsecret` 和 `body` 只参与签名，不放进 URL/query**；body 正常作为 HTTP 请求体发送。

### 3.4 验证样本（官方签名工具实测）

固定 `appid=APP / appsecret=SECRET / noncestr=NON / version=1.0 / timestamp=1591606159 / interfaceName=aikucun.item.add`：

- 无 body：待签名串
  `appid=APP&appsecret=SECRET&format=json&interfaceName=aikucun.item.add&noncestr=NON&timestamp=1591606159&version=1.0`
  → sign `21cd055cb5b44bf66725938f8ab931af54f84797`
- body=`{}`：在上述集合中加入 `body={}`（`body` 排在 `appsecret` 与 `format` 之间）
  → sign `fa7c2c057fb1272e698a4a9ad0126fb0c1beed8a`
- body=`{"a":"1"}` → sign `76a9abe8646ac31e950b18d0ca79844ba8fe99ad`
- body=`{"brandId":"123","prodName":"test"}` → sign `16ec3fb0a436f50df5c85906c615173ca56fd073`
- GET query 业务参数 `a=1`：`a` 排在 `appid` 之前（`a` < `appid`）
  → sign `8bc754661f788e9c5a2a872eafa66966d18b98c4`

### 3.5 Kotlin 参考实现

```kotlin
object AikucunSigner {
    fun sign(
        appId: String,
        appSecret: String,
        interfaceName: String,
        bodyJson: String?,           // POST JSON 原文；GET 传 null
        queryParams: Map<String, String> = emptyMap(),
        accessToken: String? = null,
    ): SignResult {
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val ts = System.currentTimeMillis() / 1000
        val p = TreeMap<String, String>()  // ASCII 字典序
        p["appid"] = appId
        p["format"] = "json"
        p["interfaceName"] = interfaceName
        p["noncestr"] = nonce
        p["timestamp"] = ts.toString()
        p["version"] = "1.0"
        if (!accessToken.isNullOrBlank()) p["accessToken"] = accessToken
        queryParams.forEach { (k, v) -> p[k] = v }
        if (!bodyJson.isNullOrBlank()) p["body"] = bodyJson   // 整段 JSON 作为 body
        p["appsecret"] = appSecret                           // 最后参与签名
        val raw = p.entries.joinToString("&") { "${it.key}=${it.value}" }
        val sign = DigestUtils.sha1Hex(raw)                  // 或 hutool SecureUtil.sha1(raw)
        return SignResult(nonce, ts.toString(), sign)
    }
}
```

> 注意：实际发请求时，query 里**不带** `appsecret` 和 `body` 这两个键；URL 上只放公共参数 + accessToken + sign。

## 4. 授权

- **自研应用（品牌方自用）**：直接用 `appid/appsecret` 签名即可，accessToken 可不传。
- **ISV 服务商应用**：走 OAuth 授权码模式。
  - 商家授权后拿到 `code`；
  - 调 `aikucun.auth.token.create`（文档 id=29），入参 `code`，返回 `accessToken / refreshToken / expireTime / refreshExpireTime / shopCode / merchantCode / merchantName`；
  - 调 `aikucun.auth.token.refresh`（id=30）刷新。

## 5. 商品发布核心接口（文档 id 表）

### 类目 / 品牌（发布前置）
| id | interfaceName | 说明 |
| --- | --- | --- |
| 35 | `aikucun.merchant.brand.list` | 获取商家可经营品牌（brandId/brandName） |
| 37 | `aikucun.merchant.category.list` | 获取商家可发布的品牌类目 |
| 34 | `aikucun.category.descendant.list` | 获取商家可发布子类目 |
| 33 | `aikucun.category.chidlren.list` | 获取类目（文档里 children 拼写为 chidlren） |
| 257 | `aikucun.category.categoryTree.list` | 全部类目树 |
| 36 | `aikucun.category.property.list` | 入参 categoryCode，取类目属性 |
| 247 | `aikucun.category.productType.list` | 取商品类型 productTypeCode |

类目属性（id=36）返回字段要点：
- `propertyCode` / `propertyName`；
- `propertyType`：**0 基本属性、1 销售属性、2 度量衡属性**（销售属性放 SKU）；
- `inputType`：1 输入框、2 多选、3 下拉单选、4 日期；
- `propertyValues[].propertyValue/propertyValueCode`、`required`、`allowCustomPropertyValue`。

### 图片
| id | interfaceName | 说明 |
| --- | --- | --- |
| 20 | `aikucun.product.image.upload` | multipart：`file`（必填）、`sceneName`（必填）、`fileTag`（可选） |

- `sceneName`：`mainpic` 主轮播图、`detailpic` 详情图、`productvideo`、`materialpic` 素材图、`materialvideo`；
- 返回 `data.fileId`（图片 ID）、`data.relativeUrl`；
- 商品提交时图片对象用 **`resourceId` = fileId**（不是 URL）。

### 商品
| id | interfaceName | 说明 |
| --- | --- | --- |
| 225 | `aikucun.item.addProduct` | **新增商品（新，推荐）** |
| 226 | `aikucun.item.modifyProduct` | 修改商品（新） |
| 38 | `aikucun.item.add` | 新增商品（旧） |
| 69 | `aikucun.item.modify` | 修改商品（旧） |
| 72 | `aikucun.item.get` | 商品详情 |
| 71 | `aikucun.item.search` | 商品搜索 |
| 285 | `akucun.item.getSpuInfo` | SPU 信息（注意接口名 akucun 少 i） |
| 227 | `aikucun.item.sku.modifySku` | 修改 SKU |
| 56 | `aikucun.item.mer.sku.list` | 商家 SKU 列表 |
| 40 | `aikucun.item.pic.bind` | 图片绑定 |

## 6. 新增商品（新版 `aikucun.item.addProduct`，id=225）字段与本地映射

> 该接口是「商品基础信息 + 基本属性 + 销售属性 + 图文详情」的聚合接口，与本地 款号/货号/颜色/尺码 模型完全契合。

顶层：
- `brandId`(int,必填) 品牌；`categoryCode`(string,必填) 三级类目；`productTypeCode`(string,必填) 商品类型；
- `merStyleNo`(string,必填) **商品款号 SPU = 本地 product.osn**；
- `productName`(必填) 商品名；`productTitleName` 副标题；`operator` 操作人；
- `sevenDayReturnGoods`(int,必填) 0 不支持 / 1 支持 / 2 支持(拆封后不支持) / 3 支持(激活后不支持)；
- `isExchangeGoods`(boolean,必填) 是否支持换货；
- `mainImageList[]`(4–6 张) 主图：`resourceId`(必填)、`picUrl`、`position`；
- `detailImageList[]`(≤30 张) 详情图：同上；
- `sizeImage` 尺码图：`resourceId`(必填)；`swingTagImage` 吊牌图：`resourceId`(必填)；
- `propertyList[]`(必填) 基本属性：`propertyCode` + `propertyValues[]{propertyValue,priority}`；
- `productTypePropertyList[]` 商品类型属性；
- `productSalesPropertyList[]`(必填) 销售属性定义（颜色、尺码）：
  - `propertyCode`(必填)、`propertyName`、`priority`；
  - `propertyValueList[]{value(必填), orderNum, priority, valueType}`；
- `productGroupList[]`(必填) 商品信息组，**按"主属性（通常是颜色）"分组，每个色号一组**：
  - `merchantMainPropertyNo`(必填) **商家主属性编码（色号）= 本地 sku.msn 去掉 product.osn 前缀**（如 `XA3405027205` → `205`；无法截取时兜底颜色名）；
  - `propertyPic`(必填) 该主属性图（即"色号图"，4–6 张）：`propertyCode`、`propertyValue`、`pics[]{resourceId,position}`；
  - `skuList[]`(必填) 该颜色下按尺码的 SKU：
    - `barCode`(必填) **条码 = 本地 product_sku.barcode**；
    - `merchantSkuCode` 商家 SKU 编码；`enable` 0/1；
    - `supplyPrice`(必填) 供货价、`crossedPrice`(必填) 划线价、`lowPrice`(必填) 全网最低价、`lowPriceLink`、`retailPrice`；
    - `skuProperties[]`(必填)：`propertyCode`、`propertyType`（`SALES_PROPERTY` 销售属性 / `BASIC_PROPERTY` 基础属性）、`propertyValue`。

返回 `data`：`itemCode`(spuCode)、`brandId`、`merStyleNo`、`skuList[]{skuId,barCode,merchantSkuCode}`。

### 本地图片 5 类 → 爱库存映射

| 本地 imageType | 爱库存字段 | 说明 |
| --- | --- | --- |
| MAIN 主图 | `mainImageList` | 主轮播图（4–6 张） |
| LIST 列表图 | `mainImageList` 首图/补充 | 平台无独立"列表图"，作为主图之一 |
| DETAIL 详情图 | `detailImageList` | sceneName=detailpic |
| HANGTAG 吊牌图 | `swingTagImage` | 吊牌图 |
| （色号图，msn 维度） | `productGroupList[].propertyPic` | 每个色号（颜色）一组 |
| TRANSPARENT 透明图 | `fileTag`/素材或主图标记 | 平台无独立透明图位，可按主图或素材处理 |
| —（本地暂无） | `sizeImage` 尺码图 | 如需可后续在本地新增类型 |

> 款号图（osn 维度，msn 为空）= 主图/详情/吊牌等款级图；货号图（msn 维度）= 色号图 `propertyPic`。

## 7. 发布流程（建议）

1. 读取本地 product + sku + images（用 FileStorageService.open(storageKey) 取图片字节）；
2. 校验配置（appid/appsecret/环境/默认 brandId/categoryCode/shopCode）；
3. （首次/手动）拉取并缓存：品牌列表、类目树、类目属性（销售属性 propertyCode 用于 颜色/尺码）；
4. 逐张上传图片到 `aikucun.product.image.upload`，得到 fileId，建立 本地图片ID→resourceId 映射（可缓存，避免重复上传）；
5. 组装 `addProduct`：款号→merStyleNo、色号（货号去款号前缀）→productGroup、颜色/尺码→销售属性与 skuProperties、价格→supplyPrice/crossedPrice/lowPrice；
6. 提交，落库一条发布记录（osn、平台 itemCode、状态、请求/响应、错误明细）；
7. 失败可重试（已上传图片的 fileId 复用）。

## 8. 本地系统配置项（sys_config，仿 payment 模块）

建议 key（新增 `AikucunConfigInitializer`，启动"不存在则插入"）：
- `aikucun.enabled` 总开关
- `aikucun.env` 环境 `prod`/`sandbox`
- `aikucun.app_id`、`aikucun.app_secret`（敏感，前端脱敏）
- `aikucun.app_type` 应用类型 `self`(自研,默认)/`isv`
- `aikucun.access_token`、`aikucun.refresh_token`、`aikucun.token_expire_time`（ISV）
- `aikucun.shop_code` 默认店铺编码
- `aikucun.default_brand_id`、`aikucun.default_category_code`、`aikucun.default_product_type_code`
- `aikucun.seven_day_return` 默认 7 天无理由、`aikucun.exchange_goods` 默认换货
- `aikucun.default_supply_price_ratio` / 价格映射策略（本地价→供货价/划线价/最低价）

## 9. 建议模块结构（后端 module/aikucun）

- `config/AikucunConfigInitializer.kt`、`config/AikucunConfigStore.kt`（仿 payment）
- `client/AikucunSigner.kt`、`client/AikucunClient.kt`（统一 HTTP：JSON + multipart）
- `service/AikucunAuthService.kt`（token 获取/刷新/缓存）
- `service/AikucunCatalogService.kt`（品牌/类目/属性，本地缓存）
- `service/AikucunImageService.kt`（读 FileStorageService 上传，fileId 缓存）
- `service/AikucunProductPushService.kt`（字段映射 + 发布/重试）
- `controller/AikucunConfigController.kt`（管理端配置 GET/PUT、授权、拉品牌类目）
- `controller/AikucunProductController.kt`（单款/批量发布、查发布状态、回写 itemCode）
- `entity/AikucunPublishRecordEntity.kt` + `dao/AikucunPublishRecordMapper.kt`（新表需手动执行 DDL）

## 附录：文档站数据接口（免登录，用于核对字段）

- 全部分类树：`GET https://open.aikucun.com/aiop/getcategories`
- 接口清单：`POST https://open.aikucun.com/aiop/batch-api-list`，请求体为纯数组（分类 id），如 `[15,85]`
- 单接口详情：`GET https://open.aikucun.com/aiop/api-info?id={id}&docType=1`，返回 `data` 内 `apiRequest[]`（字段树，含 name/type/required/description/children）、`apiResponse[]`、`apiReqDemo`、`apiErrorCode[]`。
- 在线签名工具：`GET https://open.aikucun.com/aiop/sign/getSign?appid=..&appsecret=..&noncestr=..&version=..&timestamp=..&interfaceName=..&queryParams=..&postParams=..&time=<毫秒>&sign=<文档站签名>`，返回 `[sign, 最终URL, body]`。

分类 id：基础API 6(7)、类目API 12(常规13)、商品API 14(常规15 / 消息85)、商品库存 53(54)、订单V2 62、售后 2。
