package com.soofashion.mpts.module.automation.service

import com.fasterxml.jackson.databind.ObjectMapper
import org.graalvm.polyglot.Context
import org.graalvm.polyglot.HostAccess
import org.graalvm.polyglot.io.IOAccess
import org.springframework.stereotype.Service
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

data class JsExecution(
    val result: Any?,
    val logs: List<String>
)

/**
 * 沙箱 JS 引擎：GraalJS，禁止宿主访问/文件 IO，单次执行带超时。
 * 脚本内可访问 params（运行时输入）、vars（前序节点变量）、rows（当前结果行），
 * 用 return 返回结果，log(...) 收集日志。
 */
@Service
class AutomationJsEngine(
    private val objectMapper: ObjectMapper
) {
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "automation-js").apply { isDaemon = true }
    }

    fun evaluate(
        code: String,
        params: Map<String, Any?>,
        vars: Map<String, Any?> = emptyMap(),
        rows: Any? = null,
        timeoutMs: Long = 5000
    ): JsExecution {
        val ctxJson = objectMapper.writeValueAsString(mapOf("params" to params, "vars" to vars, "rows" to rows))
        val wrapped = """
            (function () {
              const __ctx = JSON.parse(__json);
              const params = __ctx.params || {};
              const vars = __ctx.vars || {};
              const rows = __ctx.rows;
              const __logs = [];
              function log(v) { __logs.push(typeof v === 'string' ? v : JSON.stringify(v)); }
              const __result = (function () {
$code
              })();
              return JSON.stringify({ result: __result === undefined ? null : __result, logs: __logs });
            })()
        """.trimIndent()
        val raw = runJs(ctxJson, wrapped, timeoutMs)
        return parseResult(raw)
    }

    /** 供筛选条件脚本使用：只要返回值 */
    fun evalValue(code: String, params: Map<String, Any?>, timeoutMs: Long = 3000): Any? =
        evaluate(code, params, timeoutMs = timeoutMs).result

    /**
     * 报表列二次运算：所有表达式放进同一个沙箱一次性逐行求值，避免逐行创建上下文。
     * 表达式可引用 row（当前行对象）、index（行号，从0开始）、vars（流程变量）。
     * 以 return 开头的按语句体执行，否则按表达式 return 结果。
     */
    fun evaluateColumnExpressions(
        rows: List<Map<String, Any?>>,
        vars: Map<String, Any?>,
        exprs: Map<String, String>,
        timeoutMs: Long = 10_000
    ): List<Map<String, Any?>> {
        if (rows.isEmpty() || exprs.isEmpty()) return rows
        val ctxJson = objectMapper.writeValueAsString(mapOf("rows" to rows, "vars" to lightVars(vars)))
        val keys = exprs.keys.toList()
        val fnDefs = keys.mapIndexed { index, key ->
            val expr = exprs.getValue(key)
            val body = columnBody(expr)
            "const __f$index = function (row, index, vars) { $body };"
        }.joinToString("\n")
        val wrapped = """
            (function () {
              const __ctx = JSON.parse(__json);
              const rows = __ctx.rows || [];
              const vars = __ctx.vars || {};
              const round = Math.round, ceil = Math.ceil, floor = Math.floor;
              const rand = function (min, max) {
                const lo = Math.ceil(Number(min)), hi = Math.floor(Number(max));
                if (!isFinite(lo) || !isFinite(hi)) return Math.random();
                if (hi < lo) return lo;
                return lo + Math.floor(Math.random() * (hi - lo + 1));
              };
$fnDefs
              const __keys = ${objectMapper.writeValueAsString(keys)};
              const __fns = [${keys.indices.joinToString(", ") { "__f$it" }}];
              const out = rows.map(function (row, index) {
                const values = {};
                for (let i = 0; i < __keys.length; i++) {
                  try {
                    const v = __fns[i](row, index, vars);
                    values[__keys[i]] = (v === undefined) ? null : v;
                  } catch (e) {
                    values[__keys[i]] = null;
                  }
                }
                return values;
              });
              return JSON.stringify(out);
            })()
        """.trimIndent()
        val raw = runJs(ctxJson, wrapped, timeoutMs)
        @Suppress("UNCHECKED_CAST")
        return objectMapper.readValue(raw, List::class.java) as List<Map<String, Any?>>
    }

    /**
     * 二次运算支持表达式与语句体：
     * 以 return/if/for/while/let/const 等开头的按语句体执行（可写条件与循环），
     * 其余按表达式包成 return (...)，保持原有 Math.round(...) 等写法兼容。
     */
    private fun columnBody(expr: String): String {
        val trimmed = expr.trimStart()
        val isStatement = Regex("^(return|if|for|while|switch|try|let|const|var)\\b").containsMatchIn(trimmed)
        return if (isStatement) expr else "return ($expr);"
    }

    /** 计算列场景 vars 里常含整份 rows，避免重复传输大集合 */
    private fun lightVars(vars: Map<String, Any?>): Map<String, Any?> = vars.mapValues { (_, value) ->
        when {
            value is Collection<*> && value.size > 200 -> value.take(200)
            value is Array<*> && value.size > 200 -> value.take(200)
            else -> value
        }
    }

    private fun runJs(ctxJson: String, wrapped: String, timeoutMs: Long): String {
        val context = Context.newBuilder("js")
            .allowHostAccess(HostAccess.NONE)
            .allowHostClassLookup { false }
            .allowIO(IOAccess.NONE)
            .option("js.ecmascript-version", "2022")
            .build()
        context.getBindings("js").putMember("__json", ctxJson)
        val future = executor.submit(Callable { context.eval("js", wrapped).asString() })
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            runCatching { context.close(true) }
            future.cancel(true)
            throw IllegalStateException("脚本执行超时（超过 ${timeoutMs}ms）")
        } finally {
            runCatching { context.close(true) }
        }
    }

    private fun parseResult(raw: String): JsExecution {
        val node = objectMapper.readTree(raw)
        val logs = node.path("logs").map { it.asText() }
        val result = node.path("result").let { n ->
            if (n.isMissingNode || n.isNull) null else objectMapper.convertValue(n, Any::class.java)
        }
        return JsExecution(result, logs)
    }
}
