package com.soofashion.mpts.common.exception

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler {
    @ExceptionHandler(IllegalArgumentException::class)
    fun handleSignException(e: IllegalArgumentException): ResponseEntity<Map<String, String>> {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .body(mapOf("code" to "400", "msg" to (e.message ?: "参数错误")))
    }

    @ExceptionHandler(PermissionDeniedException::class)
    fun handlePermissionDenied(e: PermissionDeniedException): ResponseEntity<Map<String, Any?>> {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body(mapOf("code" to 403, "msg" to (e.message ?: "无权限访问"), "data" to null))
    }
}