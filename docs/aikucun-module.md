# 爱库存（aikucun）开放平台对接模块 — 实现说明

> 后端独立模块 `module/aikucun`，严格仿 `module/payment` 与 `module/storage/product` 约定。
> 不修改登录/签名/商品/订单/支付/导入等既有业务，仅读取并注入它们的 Service。

## 1. 新增文件清单（绝对路径）

包根：`D:\Document\Code\springboot\mpts\src\main\kotlin\com\soofashion\mpts\module\aikucun\`

| 文件 | 作用 |
| --- | --- |
| `client\AikucunSigner.kt` | 网关签名纯函数 `buildSign(...) -> (raw, sign)`，SHA1 40 小写 hex |
| `client\AikucunClient.kt` | 统一网关客户端：jsonPost / get / multipartUpload，hutool HttpRequest |
| `client\AikucunApiException.kt` | 平台/网络异常，携带 interfaceName/platformCode/platformMsg/raw |
| `config\AikucunConfigInitializer.kt` | `@PostConstruct` 不存在则插入，18 个 key |
| `config\AikucunConfigStore.kt` | 即时读取、gateway()、bool/str/int/decimal、isConfigured() |
| `service\AikucunAuthService.kt` | 自研空 token；ISV code 换 token / refresh，写回 sys_config |
| `service\AikucunCatalogService.kt` | 品牌/类目/子类目/类目树/类目属性/商品类型，ConcurrentHashMap+10min TTL |
| `service\AikucunImageService.kt` | 读 FileStorageService 字节并上传，按 (env,key,scene,fileTag) 缓存 fileId |
| `service\AikucunProductPushService.kt` | 字段映射 + preflight/publish/retry/记录查询/价格策略 |
| `service\AikucunBizException.kt` | 友好业务错误 |
| `entity\AikucunPublishRecordEntity.kt` | 发布记录实体 |
| `dao\AikucunPublishRecordMapper.kt` | MyBatis-Plus @Mapper |
| `dto\PushDtos.kt` | overrides / PublishRequest / BatchPublishRequest / PublishResult |
| `controller\AdminAikucunController.kt` | 全部管理端端点，代码内 ROLE_ADMIN |

测试：`src\test\kotlin\com\soofashion\mpts\module\aikucun\AikucunSignerTest.kt`（5 样本全绿）

DDL：`src\main\resources\static\sql\table\aikucun_publish_record.sql`（已在 dev 库执行）

未改动：`build.gradle`、`SecurityConfig`、任何既有业务文件。

## 2. 配置 key 清单（sys_config）

`aikucun.enabled=false`、`aikucun.env=sandbox`（prod/sandbox）、`aikucun.app_id=`、`aikucun.app_secret=`(敏感)、
`aikucun.app_type=self`(self/isv)、`aikucun.access_token=`(敏感,ISV)、`aikucun.refresh_token=`(敏感,ISV)、
`aikucun.token_expire_time=`(ISV)、`aikucun.shop_code=`、`aikucun.default_brand_id=`、`aikucun.default_category_code=`、
`aikucun.default_product_type_code=`、`aikucun.seven_day_return=1`、`aikucun.exchange_goods=true`、
`aikucun.price.supply_ratio=0.4`、`aikucun.price.crossed_use_market=true`、`aikucun.price.crossed_ratio=1.2`、
`aikucun.price.low_ratio=1.0`。

网关：prod `https://openapi.aikucun.com/route/rest`；sandbox `https://openapi-stable.akucun.com/route/rest`（沙箱少 i）。

## 3. 端点（均需登录 + ROLE_ADMIN）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/admin/aikucun/config` | 读取配置，敏感字段脱敏 |
| PUT | `/api/admin/aikucun/config` | 仅允许 DEFAULTS 内 key，拒绝 `****` 掩码 |
| GET | `/api/admin/aikucun/catalog?type=brands\|categories\|productTypes\|properties&categoryCode=&parentCode=` | 拉品牌/类目/商品类型/类目属性 |
| POST | `/api/admin/aikucun/connection-test` | 轻量拉品牌列表验证连通+签名，返回 {ok,message} |
| POST | `/api/admin/aikucun/auth/token?code=` | ISV code 换 token |
| POST | `/api/admin/aikucun/product/preflight` | 本地装配校验，不上传不提交 |
| POST | `/api/admin/aikucun/product/publish` | 正式发布 id=225 |
| POST | `/api/admin/aikucun/product/publish-batch` | 批量 |
| POST | `/api/admin/aikucun/product/retry/{recordId}` | 按记录重试 |
| GET | `/api/admin/aikucun/product/status/{productId}` | 最新一条记录摘要 |
| GET | `/api/admin/aikucun/product/records?pageNum=&pageSize=&productId=&osn=&status=` | 分页记录 |
| GET | `/api/admin/aikucun/product/records/{id}` | 记录详情 |

请求体：`{ productId, overrides?{brandId,categoryCode,productTypeCode,shopCode,sevenDayReturn,exchangeGoods,price{supplyRatio,crossedRatio,lowRatio,crossedUseMarket},colorMsn} }`；批量 `{ productIds:[...], overrides? }`。

返回 `PublishResult`：success/productId/osn/itemCode?/recordId?/status/env/groupCount/imageCount/skuCount/imageResults[]/skuResults[]/groupResults[]/warnings[]/errors[]/message?。preflight 无 itemCode、status=PENDING。

## 4. 字段映射要点（本地 → addProduct id=225）

- `merStyleNo=product.osn`；`productName=product.name`；`operator=当前用户`。
- 图片归属 `effectiveMsn`：`img.msn` 非空用它；否则解析 url 路径段定位 osn 后第 1 段。
- 款级（effectiveMsn=null）LIST+MAIN+TRANSPARENT → `mainImageList`（期望 4-6，否则 warning）；全部 DETAIL 汇总 → `detailImageList`（≤30）；首张 HANGTAG → `swingTagImage`。
- `productGroupList` 按 SKU 颜色分组：`merchantMainPropertyNo`=overrides.colorMsn[color] ?: 组内首个 sku.msn 去掉款号前缀（色号，如 XA3405027205→205）?: 颜色名（兜底 warning）；该色号 MAIN/LIST 图 → `propertyPic.pics`；每尺码一个 SKU：`barCode=sku.barcode`、`enable=sku.status`、`supplyPrice/crossedPrice/lowPrice` 按价格策略换算（保证 supply≤low≤crossed，不满足就近修正并 warning）。
- 价格：supply=sale×supplyRatio；crossed=marketPrice（crossedUseMarket 时）否则 sale×crossedRatio；low=sale×lowRatio；均 2 位小数。
- 销售属性颜色/尺码由类目属性 propertyType=1 按 propertyName 含「颜色/色」「尺码/码」识别 propertyCode；值不允许自定义且不在候选值 → warning。
- 缺 appid/appsecret/brandId/categoryCode/productTypeCode → 返回友好业务错误（不调用平台）。

## 5. 签名单测结果

`.\gradlew.bat test --tests "*AikucunSignerTest*"`：tests=5 failures=0 errors=0。
5 个官方样本 sign 全等：21cd055c…、fa7c2c05…、76a9abe8…、16ec3fb0…、8bc75466…。

## 6. 填真实凭证后怎么用

1. 进入「系统配置」（或直接 PUT `/api/admin/aikucun/config`）：填 `aikucun.app_id`、`aikucun.app_secret`，把 `aikucun.enabled` 设为 `true`，按需要设 `aikucun.env=sandbox/prod`、默认 brandId/categoryCode/productTypeCode/shopCode。
2. POST `/api/admin/aikucun/connection-test`：返回 `{ok:true}` 即连通与签名正确。
3. GET `/api/admin/aikucun/catalog?type=brands` 拉品牌；`type=properties&categoryCode=xxx` 拉类目销售属性（颜色/尺码 propertyCode）。
4. 先 POST `/api/admin/aikucun/product/preflight` 看 warnings/errors，确认图片 4-6、SKU 完整；再 POST `/api/admin/aikucun/product/publish` 提交；成功后记录里回写 `itemCode`。失败可 `retry/{recordId}`。
