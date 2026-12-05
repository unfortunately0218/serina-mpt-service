package com.soofashion.mpts.module.aikucun.service

/** 爱库存友好业务错误（控制器捕获后返回 400 + 提示，不抛裸 500） */
class AikucunBizException(message: String) : RuntimeException(message)
