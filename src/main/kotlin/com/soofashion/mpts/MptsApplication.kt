package com.soofashion.mpts

import org.mybatis.spring.annotation.MapperScan
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
@MapperScan("com.soofashion.mpts.module.**.dao")
class MptsApplication

fun main(args: Array<String>) {
    runApplication<MptsApplication>(*args)
}