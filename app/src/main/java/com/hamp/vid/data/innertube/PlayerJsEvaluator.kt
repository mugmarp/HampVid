package com.hamp.vid.data.innertube

import org.json.JSONObject
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.ContextFactory as RhinoContextFactory

/**
 * Sandboxed Mozilla Rhino evaluator and deterministic signature-op runner
 * for YouTube player challenge functions.
 */
internal object PlayerJsEvaluator {

    private class RhinoExecutionLimitError(message: String) : Error(message)

    private class TimedRhinoContextFactory(
        private val maxInstructions: Long = 3_000_000L,
        private val timeoutMs: Long = 3_000L
    ) : RhinoContextFactory() {
        private class TimedContext(factory: RhinoContextFactory) : RhinoContext(factory) {
            val startedAtMs: Long = System.currentTimeMillis()
            var instructions: Long = 0L
        }

        override fun makeContext(): RhinoContext = TimedContext(this).apply {
            isInterpretedMode = true
            languageVersion = RhinoContext.VERSION_ES6
            instructionObserverThreshold = 50_000
        }

        override fun observeInstructionCount(cx: RhinoContext, instructionCount: Int) {
            val timed = cx as? TimedContext ?: return
            timed.instructions += instructionCount
            if (timed.instructions > maxInstructions ||
                System.currentTimeMillis() - timed.startedAtMs > timeoutMs
            ) {
                throw RhinoExecutionLimitError("Cipher JS evaluation exceeded safety budget.")
            }
        }
    }

    private val timedRhinoFactory = TimedRhinoContextFactory()

    private const val RHINO_SAFE_SHIM =
        "var window=this,self=this,globalThis=this,g=this;" +
            "var console={log:function(){},warn:function(){},error:function(){}};" +
            "var setTimeout=function(){return 0;},clearTimeout=function(){};" +
            "var navigator={userAgent:'Mozilla/5.0',language:'en-US',platform:'Win32',languages:['en-US','en']};" +
            "var document={cookie:'',URL:'https://www.youtube.com/',domain:'www.youtube.com'};" +
            "var location={href:'https://www.youtube.com/',hostname:'www.youtube.com',protocol:'https:',origin:'https://www.youtube.com'};"

    fun applySigOps(sig: String, ops: List<PlayerJsParser.SigOperation>): String {
        val chars = sig.toMutableList()
        for (op in ops) {
            when (op.op) {
                PlayerJsParser.SigOpType.REVERSE -> chars.reverse()
                PlayerJsParser.SigOpType.SPLICE -> {
                    val count = op.arg.coerceIn(0, chars.size)
                    repeat(count) { chars.removeAt(0) }
                }
                PlayerJsParser.SigOpType.SWAP -> {
                    if (chars.isNotEmpty()) {
                        val idx = op.arg % chars.size
                        val tmp = chars[0]
                        chars[0] = chars[idx]
                        chars[idx] = tmp
                    }
                }
            }
        }
        return chars.joinToString("")
    }

    fun evaluateRhinoModernCall(
        fnName: String,
        arg1: Int,
        arg2: Int,
        input: String,
        prelude: String
    ): String {
        val rhino = timedRhinoFactory.enterContext()
        return try {
            val scope = rhino.initStandardObjects()
            val script = buildString {
                append("(function(){\n")
                append(RHINO_SAFE_SHIM).append('\n')
                append(prelude).append('\n')
                append("return ").append(fnName).append('(')
                    .append(arg1).append(',').append(arg2).append(',')
                    .append(JSONObject.quote(input)).append(");\n")
                append("})();")
            }
            rhino.evaluateString(scope, script, "yt-modern-challenge-solver", 1, null)?.toString() ?: ""
        } catch (err: RhinoExecutionLimitError) {
            throw IllegalStateException(err.message, err)
        } finally {
            RhinoContext.exit()
        }
    }

    fun evaluateRhinoTransform(
        input: String,
        paramName: String,
        fnBody: String,
        prelude: String?
    ): String {
        val rhino = timedRhinoFactory.enterContext()
        return try {
            val scope = rhino.initStandardObjects()
            val script = buildString {
                append("(function(){\n")
                append(RHINO_SAFE_SHIM).append('\n')
                if (!prelude.isNullOrBlank()) {
                    append(prelude).append('\n')
                }
                append("return (function(").append(paramName).append("){")
                append(fnBody)
                append("})(").append(JSONObject.quote(input)).append(");\n")
                append("})();")
            }
            rhino.evaluateString(scope, script, "yt-challenge-solver", 1, null)?.toString() ?: ""
        } catch (err: RhinoExecutionLimitError) {
            throw IllegalStateException(err.message, err)
        } finally {
            RhinoContext.exit()
        }
    }
}
