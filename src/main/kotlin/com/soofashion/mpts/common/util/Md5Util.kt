package com.soofashion.mpts.common.util

import org.apache.commons.codec.digest.DigestUtils

object Md5Util {
    fun md5Encode(str: String): String {
        return DigestUtils.md5Hex(str)
    }
}