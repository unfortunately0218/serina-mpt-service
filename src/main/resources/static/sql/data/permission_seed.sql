-- 权限种子数据（全新库初始化用；运行期由 AppInitConfig.initMenuPermissions 按 code 幂等补齐）
-- 基于前端路由结构初始化菜单权限

-- 仪表盘
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(1, 0, '仪表盘', 'dashboard', 1, '/dashboard', 1),
(2, 1, '控制台', 'dashboard:console', 1, '/dashboard/console', 1);

-- 商品管理
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(3, 0, '商品管理', 'product', 1, '/product/list', 1),
(4, 3, '商品列表', 'product:list', 1, '/product/list', 1),
(45, 3, '商品资质', 'product:qualification', 1, '/product/qualification', 1),
(30, 3, '品牌管理', 'product:brand', 1, '/product/brand', 1);

-- 商品列表功能权限（按钮级）
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(53, 4, '查询商品', 'product:list:view', 2, NULL, 1),
(46, 4, '新增商品', 'product:list:create', 2, NULL, 1),
(47, 4, '编辑商品', 'product:list:edit', 2, NULL, 1),
(48, 4, '删除商品', 'product:list:delete', 2, NULL, 1),
(49, 4, '导入商品', 'product:list:import', 2, NULL, 1),
(50, 4, '导出商品', 'product:list:export', 2, NULL, 1),
(51, 4, '商品上下架', 'product:list:shelf', 2, NULL, 1),
(52, 4, '发布爱库存', 'product:list:publish', 2, NULL, 1),
(186, 4, '查看成本', 'product:list:cost-view', 2, NULL, 1),
(187, 4, '查看底价', 'product:list:floor-view', 2, NULL, 1),
(66, 4, '导入成本底价', 'product:list:price-import', 2, NULL, 1);

-- 唯品会价格体系（商品管理下的二级菜单）
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(67, 3, '唯品会价格体系', 'product:price-plan', 1, '/product/price-plan', 1),
(68, 67, '查询价格体系', 'product:price-plan:view', 2, NULL, 1),
(69, 67, '调整价格与备注', 'product:price-plan:edit', 2, NULL, 1),
(188, 67, '导入价格体系', 'product:price-plan:import-price', 2, NULL, 1),
(189, 67, '导入平台对标价', 'product:price-plan:import-benchmark', 2, NULL, 1),
(71, 67, '导出报名表与价格体系', 'product:price-plan:export', 2, NULL, 1);

-- 品牌管理功能权限（按钮级）
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(54, 30, '编辑品牌', 'product:brand:edit', 2, NULL, 1),
(55, 30, '删除品牌', 'product:brand:delete', 2, NULL, 1);

-- 系统配置功能权限（按钮级）
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(56, 10, '查看配置', 'system:config:view', 2, NULL, 1),
(57, 10, '修改配置', 'system:config:write', 2, NULL, 1);

-- 订单管理
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(5, 0, '订单管理', 'order', 1, '/order', 1),
(6, 5, '订单列表', 'order:list', 1, '/order/list', 1),
(24, 5, '爱库存订单', 'order:aikucun', 1, '/order/aikucun', 1);

INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(190, 5, '聚水潭', 'order:jst', 1, '/order/jst', 1),
(191, 190, '查询聚水潭订单', 'order:jst:view', 2, NULL, 1),
(192, 190, '导入聚水潭订单', 'order:jst:import', 2, NULL, 1);

-- 系统管理
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(7, 0, '系统管理', 'system', 1, '/system', 1),
(8, 7, '用户管理', 'system:user', 1, '/system/user', 1),
(9, 7, '角色管理', 'system:role', 1, '/system/role', 1),
(10, 7, '系统配置', 'system:config', 1, '/system/config', 1),
(23, 7, '操作日志', 'system:operation-log', 1, '/system/operation-log', 1);

-- 唯品会销售
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(11, 0, '唯品会销售', 'compass', 1, '/compass', 1),
(12, 11, '货号销售明细', 'compass:sales', 1, '/compass/sales', 1),
(13, 11, '款号前缀分仓', 'compass:warehouse-prefix', 1, '/compass/warehouse-prefix', 1),
(14, 11, '款式批量监控', 'compass:style-monitor', 1, '/compass/style-monitor', 1),
(20, 11, '销售数据总览', 'compass:analysis:overview', 1, '/compass/analysis/overview', 1),
(21, 11, '销售三级品类分析', 'compass:analysis:category', 1, '/compass/analysis/category', 1),
(22, 11, '新品动销率分析', 'compass:analysis:new-product', 1, '/compass/analysis/new-product', 1),
(31, 11, '各仓在线款数分析', 'compass:analysis:warehouse-online', 1, '/compass/analysis/warehouse-online', 1),
(32, 11, '各仓销售对比时间轴', 'compass:analysis:warehouse-timeline', 1, '/compass/analysis/warehouse-timeline', 1),
(33, 11, '单品分析', 'compass:analysis:product', 1, '/compass/analysis/product', 1),
(34, 11, '货号销售对比', 'compass:analysis:osn-compare', 1, '/compass/analysis/osn-compare', 1),
(43, 11, '拒退分析', 'compass:analysis:reject-return', 1, '/compass/analysis/reject-return', 1);

-- 爱库存销售
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(25, 0, '爱库存销售', 'aikucun-sales', 1, '/aikucun-sales', 1),
(26, 25, '销售总览', 'aikucun-sales:overview', 1, '/aikucun-sales/overview', 1),
(27, 25, '销售品类分析', 'aikucun-sales:category', 1, '/aikucun-sales/category', 1),
(28, 25, '销售地域分析', 'aikucun-sales:region', 1, '/aikucun-sales/region', 1),
(29, 25, '销售单品分析', 'aikucun-sales:product', 1, '/aikucun-sales/product', 1);

-- 库存管理
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(15, 0, '库存管理', 'inventory', 1, '/inventory', 1),
(16, 15, '箱及仓位库存', 'inventory:box-stock', 1, '/inventory/box-stock', 1),
(17, 15, '云仓库存', 'inventory:cloud-stock', 1, '/inventory/cloud-stock', 1),
(18, 15, '断货预估', 'inventory:stockout-forecast', 1, '/inventory/stockout-forecast', 1);

-- 线下业务对账
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(35, 0, '线下业务对账', 'offline-recon', 1, '/offline-recon', 1),
(36, 35, '对账总览', 'offline-recon:overview', 1, '/offline-recon/overview', 1),
(37, 35, '对账明细', 'offline-recon:detail', 1, '/offline-recon/detail', 1),
(38, 35, '门店提成', 'offline-recon:commission', 1, '/offline-recon/commission', 1);

-- 电商数据
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(39, 0, '电商数据', 'ecommerce', 1, '/ecommerce', 1),
(40, 39, '天猫日销数据', 'ecommerce:tmall-daily', 1, '/ecommerce/tmall-daily', 1),
(41, 39, '拼多多日销数据', 'ecommerce:pdd-daily', 1, '/ecommerce/pdd-daily', 1),
(42, 39, '平台销售对比时间轴', 'ecommerce:platform-timeline', 1, '/ecommerce/platform-timeline', 1),
(61, 39, '店铺编辑', 'ecommerce:shop-edit', 1, '/ecommerce/shop-edit', 1),
(62, 39, '其他平台店铺日销', 'ecommerce:shop-daily', 1, '/ecommerce/shop-daily', 1),
(63, 39, '店铺月度目标', 'ecommerce:shop-target', 1, '/ecommerce/shop-target', 1),
(64, 39, '电商日报表', 'ecommerce:daily-report', 1, '/ecommerce/daily-report', 1);

-- AI 助手（顶部栏入口，非菜单页面）
INSERT IGNORE INTO `sys_permission` (`id`, `parent_id`, `name`, `code`, `type`, `path`, `status`) VALUES
(44, 0, 'AI 助手', 'ai:chat', 1, '/ai/chat', 1);

-- 为管理员角色分配全部权限
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`) VALUES
(1, 1), (1, 2), (1, 3), (1, 4), (1, 5), (1, 6), (1, 7), (1, 8), (1, 9), (1, 10),
(1, 11), (1, 12), (1, 13), (1, 14), (1, 19), (1, 20), (1, 21), (1, 22),
(1, 15), (1, 16), (1, 17), (1, 18), (1, 23), (1, 24), (1, 25), (1, 26),
(1, 27), (1, 28), (1, 29), (1, 30), (1, 31), (1, 32), (1, 33), (1, 34),
(1, 35), (1, 36), (1, 37), (1, 38), (1, 39), (1, 40), (1, 41), (1, 42), (1, 43), (1, 44), (1, 45),
(1, 46), (1, 47), (1, 48), (1, 49), (1, 50), (1, 51), (1, 52), (1, 53), (1, 54), (1, 55),
(1, 56), (1, 57), (1, 61), (1, 62), (1, 63), (1, 64), (1, 65), (1, 66),
(1, 67), (1, 68), (1, 69), (1, 70), (1, 71),
(1, 190), (1, 191), (1, 192);

-- 为普通用户角色分配基础权限（仅仪表盘和商品）
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`) VALUES
(2, 1), (2, 2), (2, 3), (2, 4);
