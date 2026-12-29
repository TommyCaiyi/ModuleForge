package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

data class GeneratedModule(
    val name: String,
    val description: String,
    val html: String,
    val usesAI: Boolean = false,
    val emoji: String = com.moduleforge.app.data.ModuleEmoji.DEFAULT,
    /** 联网搜索被服务端降级时附带的用户提示；正常强制搜索时为 null。 */
    val searchNotice: String? = null,
)

/**
 * 设置页连通性测试结果：能返回结果就代表文本与图片多模态两步都通过了，
 * 任意一步失败都会以 [GenerationException] 抛出（message 指明是哪一步、什么原因）。
 */
data class ConnectionReport(
    val message: String,
)

/** 流式生成过程中的实时进度，供生成页展示。 */
data class GenerationProgress(
    val contentChars: Int = 0,
    val reasoningChars: Int = 0,
    val elapsedMs: Long = 0L,
    val contentTail: String = "",
    val reasoningTail: String = "",
    /** 旧源码体积相关的可见提示（完整发送的风险说明，或截断时的影响说明）。 */
    val previousNotice: String? = null,
) {
    /**
     * 状态面板的阶段文案：还没收到正文增量时是「思考中」，收到第一个正文增量后变「生成中」。
     */
    val stageLabel: String get() = if (contentChars > 0) "生成中" else "思考中"
}

/** 面向用户的生成错误，message 可直接展示。 */
class GenerationException(message: String) : Exception(message)

/** 供「是否有现成模块能满足需求」判断使用的模块摘要，只带名称与说明，不塞 HTML。 */
data class ModuleCandidate(
    val id: String,
    val name: String,
    val description: String,
)

/** 许愿前的匹配结果：[None] 表示没有合适的现有模块，[Hit] 表示可以直接打开复用。 */
sealed interface MatchOutcome {
    data object None : MatchOutcome

    data class Hit(
        val moduleId: String,
        val moduleName: String,
        val reason: String,
    ) : MatchOutcome

    /** 只覆盖了部分子需求：带每个候选的覆盖/缺口明细，供「三选一」卡片展示。 */
    data class Partial(val candidates: List<MatchCandidate>) : MatchOutcome
}

/** 部分命中的一个候选：模块 + 覆盖点 + 缺口 + 覆盖率。 */
data class MatchCandidate(
    val moduleId: String,
    val moduleName: String,
    val reason: String,
    val covered: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
    val coverage: Int = 0,
)

/** 匹配过程的实时进度，用于展示「已用时」之类的进行状态。 */
data class MatchProgress(
    val elapsedMs: Long = 0L,
    val receivedChars: Int = 0,
)

/**
 * 通过 OpenAI 兼容接口（/chat/completions，DashScope 兼容模式）流式生成自包含 HTML 模块。
 *
 * 设计约定：
 *  - 不干预模型的思考行为：不发送 enable_thinking / thinking 等参数，也不提前中止请求；
 *  - 不设置 max_tokens，输出上限交给服务端与模型自身默认值；
 *  - 需要 stream=true，逐块累加 delta.content 与 delta.reasoning_content；
 *  - 服务端忽略 stream 直接返回整段 JSON 时自动回退为普通解析；
 *  - 正文为空时回退 reasoning_content；
 *  - response_format 被 400 拒绝时去掉该参数重试；
 *  - 请求体默认带联网搜索：DashScope 为 enable_search=true + search_options.forced_search=true；
 *    智谱为 tools 里的 web_search；Kimi 为内置 $web_search（先跑一轮搜索再生成）；
 *    服务端拒绝搜索参数时按服务商降级到不带搜索，并提示用户；
 *  - JSON 不合法时带原文让模型修复一次；
 *  - 所有错误都带状态码与响应片段，并附上本次的参数尝试记录。
 */
open class ModuleGenerator(
    private val responsesConnectSeconds: Long = 15L,
    private val responsesReadSeconds: Long = 60L,
) {

    /**
     * Responses 专用客户端：连接 15s、读空闲 60s。
     * 通用的 [client] 读超时是 300s，非流式 Responses 会把整包 HTML 读完才返回，
     * 一旦服务端迟迟不返回就会整整等 5 分钟——1.3.6 的"没有任何返回"就是这条路径。
     */
    private val responsesClient = OkHttpClient.Builder()
        .connectTimeout(responsesConnectSeconds, TimeUnit.SECONDS)
        .readTimeout(responsesReadSeconds, TimeUnit.SECONDS)
        .writeTimeout(responsesConnectSeconds, TimeUnit.SECONDS)
        .build()

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun generate(
        settings: LlmSettings,
        requirement: String,
        previousHtml: String? = null,
        previousUsesAi: Boolean? = null,
        previousEmoji: String? = null,
        images: List<ImagePayload> = emptyList(),
        fusionDescription: Boolean = false,
    ): GeneratedModule =
        generateStream(
            settings, requirement, previousHtml, previousUsesAi, previousEmoji, images,
            fusionDescription = fusionDescription,
        ) {}

    /**
     * 流式生成模块；[onProgress] 会在 IO 线程被多次回调，可用于展示实时进度。
     */
    open suspend fun generateStream(
        settings: LlmSettings,
        requirement: String,
        previousHtml: String? = null,
        previousUsesAi: Boolean? = null,
        previousEmoji: String? = null,
        images: List<ImagePayload> = emptyList(),
        /** 融合改造：本次请求要求模型额外给出概括整体能力的新描述。 */
        fusionDescription: Boolean = false,
        onProgress: (GenerationProgress) -> Unit = {},
    ): GeneratedModule = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            throw GenerationException("还没有配置 API Key，请先到「设置」里填写 DashScope 的 API Key。")
        }
        if (requirement.isBlank()) {
            throw GenerationException("需求描述不能为空。")
        }

        val messages = buildMessages(
            requirement,
            previousHtml,
            previousUsesAi,
            previousEmoji,
            images,
            fusionDescription = fusionDescription,
        )
        val attempts = mutableListOf<String>()
        val searchNotices = mutableListOf<String>()

        var completion = streamWithFallbacks(
            settings, messages, onProgress, attempts, searchNotices, images.isNotEmpty(),
        )

        // 正文为空时先用 reasoning_content；两个都空则补一条「直接输出 JSON」的提示再要一次
        if (!completion.hasText) {
            completion = streamWithFallbacks(
                settings,
                withNudge(messages),
                onProgress,
                attempts,
                searchNotices,
                images.isNotEmpty(),
            )
        }
        if (!completion.hasText) throw emptyResponseError(completion, attempts)

        val module = when (val outcome = parseOutcome(completion.text)) {
            is ParseOutcome.Ok -> outcome.module

            is ParseOutcome.Fail -> {
                // 服务端输出上限已经用尽，再让模型修复也没有意义
                if (completion.isTruncated) throw truncatedError(completion, outcome.reason, attempts)

                val repaired = streamWithFallbacks(
                    settings,
                    buildRepairMessages(completion.text),
                    onProgress,
                    attempts,
                    searchNotices,
                )
                if (!repaired.hasText) throw emptyResponseError(repaired, attempts)

                when (val second = parseOutcome(repaired.text)) {
                    is ParseOutcome.Ok -> second.module
                    is ParseOutcome.Fail -> {
                        if (repaired.isTruncated) throw truncatedError(repaired, second.reason, attempts)
                        throw GenerationException(
                            buildString {
                                append("模型返回的内容不是合法 JSON（${second.reason}）。")
                                append("\n响应片段：")
                                append(repaired.snippet)
                                append("\n可以点击重试；若反复出现，请更换模型或简化需求。")
                                append(attemptsBlock(attempts))
                            }
                        )
                    }
                }
            }
        }
        return@withContext module.copy(
            searchNotice = searchNotices.distinct().joinToString(" ").ifBlank { null },
        )
    }

    /**
     * 设置页的连通性检查：先测文本，再发一张最小图片验证多模态能力。
     * 只有两步都通过才算成功；文本通过但图片不被支持时整体判失败，并说明卡在哪一步。
     */
    suspend fun testConnection(settings: LlmSettings): ConnectionReport = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) throw GenerationException("请先填写 API Key 再做测试。")
        val textMessages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", "只回复两个字：正常")
                }
            )
        }
        val completion = try {
            request(settings, textMessages)
        } catch (e: ApiHttpException) {
            throw GenerationException("文本测试未通过：${e.toGenerationException().message}")
        }
        if (!completion.hasText) {
            val reason = emptyResponseError(completion, emptyList()).message.orEmpty()
            throw GenerationException("文本测试未通过：$reason")
        }

        val model = completion.model.ifBlank { settings.model }
        val reply = completion.text.trim().replace("\n", " ").take(40)
        val base = "连接成功（model=$model），文本回复：「$reply」"

        // 第二步：带一张 128×128 的测试图片，确认服务端接受 image_url 形式的多模态内容
        val sample = ImagePreparer.testSample()
        val visionMessages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "user")
                    put(
                        "content",
                        VisionMessages.userContent("这张图片是什么颜色？只回复颜色。", listOf(sample)),
                    )
                }
            )
        }
        val vision = try {
            request(settings, visionMessages)
        } catch (e: ApiHttpException) {
            if (e.code in IMAGE_REJECT_CODES && VisionMessages.indicatesImageRejection(e.body)) {
                throw GenerationException(
                    "图片多模态测试未通过：该模型不支持图片多模态输入。" +
                        VisionMessages.imageUnsupportedMessage(model, e.body, SNIPPET_LIMIT),
                )
            }
            throw GenerationException("图片多模态测试未通过：${e.toGenerationException().message}")
        }
        if (!vision.hasText) {
            throw GenerationException(
                "图片多模态测试未通过：模型接受了图片但回复为空，无法确认图片多模态输入能力。" +
                    "响应片段：${vision.snippet}",
            )
        }
        ConnectionReport(
            message = buildString {
                append(base)
                append("\n图片多模态测试通过：图片输入可用（已用 128×128 的测试图片验证 image_url）。")
            },
        )
    }

    // ---------------------------------------------------------------- matching

    /**
     * 判断现有模块里是否已经有一个能直接满足 [requirement] 的。
     *
     * 只把模块的「名称 + 说明」交给模型做语义判断（不做关键词硬匹配），命中时返回该模块。
     * 与生成共用同一套设置（Base URL / 模型 / API Key）与 HTTP 通道，但提示词与参数独立，
     * 不会影响生成流程。请求失败、超时或返回无法解析时抛 [GenerationException]，
     * 由调用方决定是降级为直接生成还是让用户重试。
     */
    open suspend fun matchExistingModule(
        settings: LlmSettings,
        requirement: String,
        modules: List<ModuleCandidate>,
        onProgress: (MatchProgress) -> Unit = {},
    ): MatchOutcome = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            throw GenerationException("还没有配置 API Key，请先到「设置」里填写 DashScope 的 API Key。")
        }
        if (requirement.isBlank()) throw GenerationException("需求描述不能为空。")
        // 模块库为空时没有任何可匹配的对象，直接按未命中处理，不发起请求
        if (modules.isEmpty()) return@withContext MatchOutcome.None

        val messages = buildMatchMessages(requirement, modules)
        val completion = try {
            withTimeout(MATCH_TIMEOUT_MS) {
                requestMatch(settings, messages) { progress ->
                    onProgress(
                        MatchProgress(
                            elapsedMs = progress.elapsedMs,
                            receivedChars = progress.contentChars + progress.reasoningChars,
                        )
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw GenerationException(
                "匹配超时（${MATCH_TIMEOUT_MS / 1000} 秒内没有结果）。可以直接生成，也可以重试匹配。"
            )
        }
        if (!completion.hasText) {
            throw GenerationException(
                buildString {
                    append("匹配请求没有返回内容（finish_reason=")
                    append(completion.finishReason.ifBlank { "未知" })
                    append("）。\n响应片段：")
                    append(completion.snippet.ifBlank { "（无内容）" })
                }
            )
        }
        parseMatchOutcome(completion.text, modules)
    }

    /** 匹配请求：只需判断语义，不带任何外部资料与厂商参数。 */
    private suspend fun requestMatch(
        settings: LlmSettings,
        messages: JSONArray,
        onProgress: (GenerationProgress) -> Unit,
    ): Completion = try {
        streamRequest(settings, messages, onProgress = onProgress)
    } catch (e: ApiHttpException) {
        throw e.toGenerationException()
    } catch (e: IOException) {
        throw GenerationException("网络请求失败：${e.message ?: "连接被中断"}。请检查网络后重试。")
    }

    /**
     * 解析匹配结果；JSON 不合法时抛 [GenerationException]（调用方据此提示重试或直接生成）。
     * 模型声称命中但给的 ID/名称对不上时会按未命中处理，避免跳到不相干的模块。
     */
    internal fun parseMatchOutcome(raw: String, modules: List<ModuleCandidate>): MatchOutcome {
        val jsonText = extractJsonObject(raw)
            ?: throw GenerationException("匹配结果里没有约定的 JSON。\n响应片段：${raw.take(SNIPPET_LIMIT)}")
        val obj = runCatching { JSONObject(jsonText) }.getOrElse {
            runCatching { JSONObject(sanitizeJson(jsonText)) }.getOrElse {
                throw GenerationException("匹配结果不是合法 JSON：${jsonText.take(SNIPPET_LIMIT)}")
            }
        }

        val matched = firstBoolean(obj, "match", "matched", "hit", "exists") ?: false
        if (!matched) return MatchOutcome.None

        val id = firstNonBlank(obj, "id", "moduleId", "module_id")?.trim().orEmpty()
        val name = firstNonBlank(obj, "name", "moduleName", "module_name", "title")?.trim().orEmpty()
        val reason = firstNonBlank(obj, "reason", "why", "explanation")?.trim().orEmpty().take(120)
        val candidatesJson = obj.optJSONArray("candidates")
        if (candidatesJson != null) {
            val candidates = buildCandidates(candidatesJson, modules)
            if (candidates.isNotEmpty()) {
                val complete = firstBoolean(obj, "complete", "fullyMatched", "fully_matched") ?: false
                return if (complete) {
                    MatchOutcome.Hit(candidates[0].moduleId, candidates[0].moduleName, candidates[0].reason)
                } else {
                    MatchOutcome.Partial(candidates)
                }
            }
        }

        val target = modules.firstOrNull { id.isNotBlank() && it.id == id }
            ?: modules.firstOrNull { name.isNotBlank() && it.name.trim() == name }
            ?: return MatchOutcome.None
        return MatchOutcome.Hit(target.id, target.name, reason)
    }

    /** 解析 candidates 数组；id/name 必须能在候选模块里找到，否则丢弃该条。 */
    private fun buildCandidates(array: JSONArray, modules: List<ModuleCandidate>): List<MatchCandidate> {
        val result = mutableListOf<MatchCandidate>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = firstNonBlank(item, "id", "moduleId", "module_id")?.trim().orEmpty()
            val name = firstNonBlank(item, "name", "moduleName", "module_name", "title")?.trim().orEmpty()
            val target = modules.firstOrNull { id.isNotBlank() && it.id == id }
                ?: modules.firstOrNull { name.isNotBlank() && it.name.trim() == name }
                ?: continue
            if (result.any { it.moduleId == target.id }) continue
            val covered = stringList(item.optJSONArray("covered")).take(4)
            val missing = stringList(item.optJSONArray("missing")).take(4)
            val coverage = item.optInt("coverage", -1).takeIf { it in 0..100 }
                ?: if (covered.isEmpty() && missing.isEmpty()) 100
                else (covered.size * 100 / (covered.size + missing.size).coerceAtLeast(1))
            result += MatchCandidate(
                moduleId = target.id,
                moduleName = target.name,
                reason = firstNonBlank(item, "reason", "why", "explanation")?.trim().orEmpty().take(120),
                covered = covered,
                missing = missing,
                coverage = coverage,
            )
        }
        return result.sortedByDescending { it.coverage }
    }

    private fun stringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length())
            .mapNotNull { array.optString(it).trim().takeIf { text -> text.isNotBlank() } }
            .map { it.take(40) }
    }

    private fun firstBoolean(obj: JSONObject, vararg keys: String): Boolean? {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            return obj.optBoolean(k)
        }
        return null
    }

    private fun buildMatchMessages(
        requirement: String,
        modules: List<ModuleCandidate>,
    ): JSONArray {
        val system = """
            你是「愿望魔方」的助手。用户描述了一个想要的功能或碰到的麻烦，你要判断现有模块里是否已经有一个能直接满足它。
            判断依据是模块名称与说明表达的功能语义，不要只做关键词比对：
            - 只有当某个模块的核心用途已经覆盖用户需求的主体时，才算满足；名称相似、用途只沾边都不算。
            - 用户的需求需要现有模块没有的核心能力时，算不满足。
            - 最多选一个模块；多个都合适时选最贴切的那个。
            - 只根据给出的模块判断，不要编造列表之外的模块。

            如果只是部分覆盖（模块能满足一部分子需求，但还缺关键能力），也要给出候选，并逐条说明覆盖与缺口：
            - covered：该模块已经能满足的子需求（每条不超过 20 字，最多 4 条）；
            - missing：该模块仍缺少的子需求（同上）；
            - coverage：覆盖比例 0-100 的整数，按子需求条数估算；
            - 多个候选按 coverage 从高到低排列，最多 3 个。

            输出必须是唯一的 JSON 对象，不要解释、不要 Markdown 代码块，结构如下：
            {"match": true 或 false, "complete": true 表示完全覆盖, "id": "首选模块 id",
             "reason": "一句话说明",
             "candidates": [{"id": "模块 id", "reason": "一句话", "covered": ["..."], "missing": ["..."], "coverage": 60}]}
          """.trimIndent()

        val listing = modules.joinToString("\n") { module ->
            val desc = module.description.trim().ifBlank { "（未填写）" }
            "- id=${module.id}｜名称=${module.name.trim().take(40)}｜说明=${desc.take(200)}"
        }
        val userText = """
            现有模块共 ${modules.size} 个：
            $listing

            用户的需求：
            ${requirement.trim()}

            请判断是否已有模块能满足该需求，并按约定输出 JSON。
          """.trimIndent()

        return JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", system)
                }
            )
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", userText)
                }
            )
        }
    }

    // ---------------------------------------------------------------- retry

    private fun withNudge(messages: JSONArray): JSONArray {
        val copy = JSONArray()
        for (i in 0 until messages.length()) copy.put(messages.getJSONObject(i))
        copy.put(
            JSONObject().apply {
                put("role", "system")
                put("content", "请直接输出最终的 json 结果，不要输出解释或额外文字。")
            }
        )
        return copy
    }

    private fun attemptsBlock(attempts: List<String>): String =
        if (attempts.isEmpty()) {
            ""
        } else {
            "\n本次已尝试：\n" + attempts.joinToString("\n") { "· $it" }
        }

    /**
     * 按协议尝试联网搜索：Responses + web_search → Chat Completions + enable_search → 普通请求。
     * 成功的协议按 endpoint+model 缓存，后续请求不再重复试探。
     */
    private suspend fun streamWithFallbacks(
        settings: LlmSettings,
        messages: JSONArray,
        onProgress: (GenerationProgress) -> Unit,
        attempts: MutableList<String>,
        searchNotices: MutableList<String>,
        hasImages: Boolean = false,
    ): Completion {
        var protocol = ApiProtocols.initial(settings)
        var rejection: String? = null
        var lastError: ApiHttpException? = null
        while (true) {
            val label = protocol.label
            try {
                val completion = when (protocol) {
                    // 带图片时 Responses 的 input 结构未验证，直接用 Chat Completions
                    ApiProtocol.RESPONSES_WEB_SEARCH ->
                        if (hasImages) throw ApiHttpException(400, "带图片时跳过 Responses 协议")
                        else responsesStream(settings, messages, onProgress)
                    ApiProtocol.CHAT_ENABLE_SEARCH ->
                        streamRequest(settings, messages, onProgress, withSearch = true)
                    ApiProtocol.CHAT_PLAIN ->
                        streamRequest(settings, messages, onProgress, withSearch = false)
                }
                ApiProtocols.remember(settings, protocol)
                attempts += "$label（成功）"
                return completion
            } catch (e: ApiHttpException) {
                if (hasImages && e.code in IMAGE_REJECT_CODES &&
                    VisionMessages.indicatesImageRejection(e.body)
                ) {
                    throw GenerationException(
                        VisionMessages.imageUnsupportedMessage(settings.model, e.body, SNIPPET_LIMIT)
                    )
                }
                if (e.code == 401 || e.code == 403) {
                    attempts += "$label → HTTP ${e.code}：${e.body.take(120)}"
                    throw e.toGenerationException()
                }
                // 协议或搜索参数不被接受：记录真实原因后换下一种
                if (isProtocolRejection(protocol, e.code, e.body)) {
                    rejection = "HTTP ${e.code}：${e.body.take(160)}"
                    attempts += "$label → $rejection"
                    lastError = e
                    val next = ApiProtocols.next(protocol)
                    if (next == null) {
                        throw e.toGenerationException()
                    }
                    protocol = next
                    ApiProtocols.remember(settings, protocol)
                    if (protocol == ApiProtocol.CHAT_PLAIN) {
                        ApiProtocols.notice(protocol, rejection)?.let { notice ->
                            if (notice !in searchNotices) searchNotices += notice
                        }
                    }
                    continue
                }
                attempts += "$label → HTTP ${e.code}：${e.body.take(120)}"
                throw e.toGenerationException()
            } catch (e: IOException) {
                // 超时/断连：只记一次，立刻换下一种协议，且不把失败结果写进缓存
                attempts += "$label → ${e.message ?: "网络错误"}（未缓存）"
                val next = ApiProtocols.next(protocol)
                if (next == null) {
                    throw GenerationException(
                        "网络请求失败：${e.message ?: "连接被中断"}。请检查网络后重试。"
                    )
                }
                protocol = next
                if (protocol == ApiProtocol.CHAT_PLAIN) {
                    ApiProtocols.notice(protocol, e.message?.take(120))?.let { notice ->
                        if (notice !in searchNotices) searchNotices += notice
                    }
                }
            }
        }
    }

    /** 该状态码/报错是否意味着"这个协议或搜索参数不被接受"。 */
    private fun isProtocolRejection(protocol: ApiProtocol, code: Int, body: String): Boolean {
        val lower = body.lowercase()
        return when (protocol) {
            ApiProtocol.RESPONSES_WEB_SEARCH ->
                code in setOf(400, 404, 405, 415, 422, 429, 500, 501, 503) || lower.contains("web_search")
            ApiProtocol.CHAT_ENABLE_SEARCH ->
                code == 400 && SEARCH_HINTS.any { lower.contains(it) }
            ApiProtocol.CHAT_PLAIN -> false
        }
    }

    /**
     * Responses API 流式请求：逐条解析 SSE，`response.output_text.delta` 边到边回调，
     * 也兼容整包 JSON（服务端忽略 stream 时）。
     */
    private suspend fun responsesStream(
        settings: LlmSettings,
        messages: JSONArray,
        onProgress: (GenerationProgress) -> Unit,
    ): Completion {
        val payload = ApiProtocols.responsesPayload(settings, messages, stream = true)
        val request = Request.Builder()
            .url(ApiProtocols.responsesUrl(settings))
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val call = responsesClient.newCall(request)
        val watcher = CoroutineScope(currentCoroutineContext())
            .launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
        try {
            call.execute().use { response ->
                val responseBody = response.body
                if (response.code !in 200..299) {
                    val errorText = runCatching { responseBody?.string().orEmpty() }.getOrDefault("")
                    throw ApiHttpException(response.code, errorText)
                }
                if (responseBody == null) throw ApiHttpException(response.code, "空响应")
                val contentType = response.header("Content-Type").orEmpty()
                if (contentType.contains("application/json", ignoreCase = true)) {
                    val text = ApiProtocols.responsesText(responseBody.string())
                        ?: throw ApiHttpException(response.code, "Responses 响应里没有正文")
                    onProgress(GenerationProgress(contentChars = text.length, contentTail = text.takeLast(PREVIEW_CHARS)))
                    return Completion(text, "", "stop", settings.model, text.take(SNIPPET_LIMIT))
                }

                val source = responseBody.source()
                val text = StringBuilder()
                val startedAt = System.nanoTime()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val event = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val type = event.optString("type")
                    val delta = event.optString("delta")
                    when {
                        type.contains("output_text") && delta.isNotEmpty() -> {
                            text.append(delta)
                            onProgress(
                                GenerationProgress(
                                    contentChars = text.length,
                                    elapsedMs = (System.nanoTime() - startedAt) / 1_000_000,
                                    contentTail = text.takeLast(PREVIEW_CHARS).toString(),
                                )
                            )
                        }

                        type == "response.completed" && text.isEmpty() -> {
                            event.optJSONObject("response")?.optString("output_text")
                                ?.takeIf { it.isNotBlank() }?.let { text.append(it) }
                        }
                    }
                }
                val result = text.toString()
                if (result.isBlank()) throw ApiHttpException(200, "Responses 流里没有正文")
                return Completion(result, "", "stop", settings.model, result.take(SNIPPET_LIMIT))
            }
        } catch (e: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            throw IOException("Responses 读取超时（${responsesReadSeconds}s 没有新数据）", e)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw IOException("Responses 网络错误：${e.message ?: "连接被中断"}", e)
        } finally {
            watcher.cancel()
        }
    }

    // ---------------------------------------------------------------- request

    private class ApiHttpException(val code: Int, val body: String) :
        Exception("HTTP $code: $body")

    private fun ApiHttpException.toGenerationException(): GenerationException {
        val reason = when (code) {
            401, 403 -> "API Key 无效或没有权限"
            404 -> "接口地址不存在，请检查 Base URL 是否包含 /compatible-mode/v1"
            429 -> "请求过于频繁或额度不足"
            in 500..599 -> "模型服务暂时不可用"
            else -> "请求失败"
        }
        return GenerationException(
            buildString {
                append(reason)
                append("（HTTP ")
                append(code)
                append("）。\n响应片段：")
                append(body.take(SNIPPET_LIMIT))
            }
        )
    }

    /**
     * 请求体只有 model / messages / stream：不携带任何厂商搜索或 JSON 模式参数
     * （enable_search、tools、tool_choice、thinking、response_format 全部去掉）。
     */
    private fun buildPayload(
        settings: LlmSettings,
        messages: JSONArray,
        stream: Boolean,
        withSearch: Boolean = false,
    ): JSONObject = JSONObject().apply {
        put("model", settings.model)
        put("messages", messages)
        if (stream) put("stream", true)
        if (withSearch) ApiProtocols.chatSearchPayload(this)
    }

    /** 非流式请求（仅用于连通性测试）。 */
    private fun request(settings: LlmSettings, messages: JSONArray): Completion {
        val payload = buildPayload(settings, messages, stream = false)
        val request = Request.Builder()
            .url(settings.endpoint)
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val (code, body) = try {
            client.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: SocketTimeoutException) {
            throw timeoutException(e)
        } catch (e: IOException) {
            throw GenerationException("网络请求失败：${e.message ?: "无法连接网络"}。请检查网络后重试。")
        }

        if (code !in 200..299) throw ApiHttpException(code, body)
        return parseCompletion(body)
    }

    /** 流式请求：逐行读取 SSE，支持取消（协程取消时立刻断开连接）。 */
    private suspend fun streamRequest(
        settings: LlmSettings,
        messages: JSONArray,
        onProgress: (GenerationProgress) -> Unit,
        withSearch: Boolean = false,
    ): Completion {
        val payload = buildPayload(settings, messages, stream = true, withSearch = withSearch)
        val request = Request.Builder()
            .url(settings.endpoint)
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val call = client.newCall(request)
        // 协程取消时立刻断开连接。invokeOnCompletion 要等协程体退出才回调，
        // 而协程体正阻塞在 execute() 上，所以用一个随时可取消的子协程来监听。
        val watcher = CoroutineScope(currentCoroutineContext())
            .launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }

        try {
            call.execute().use { response ->
                val responseBody = response.body
                if (response.code !in 200..299) {
                    val errorText = runCatching { responseBody?.string().orEmpty() }.getOrDefault("")
                    throw ApiHttpException(response.code, errorText)
                }
                if (responseBody == null) {
                    throw GenerationException("模型响应为空（HTTP ${response.code}），请点击重试。")
                }
                return readStreamBody(responseBody, onProgress)
            }
        } catch (e: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            throw IOException("读取超时（${READ_TIMEOUT_SECONDS}s 没有新数据）：${e.message ?: "timeout"}", e)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw IOException("网络错误：${e.message ?: "连接被中断"}", e)
        } finally {
            watcher.cancel()
        }
    }

    private fun timeoutException(e: SocketTimeoutException): GenerationException {
        val detail = e.message ?: "timeout"
        return GenerationException(
            "请求超时（连接超时 ${CONNECT_TIMEOUT_SECONDS} 秒，${READ_TIMEOUT_SECONDS} 秒内没有收到新数据）：$detail。" +
                "\n可点击重试；思考型模型的首次响应可能较慢，请保持网络畅通。"
        )
    }

    private enum class BodyMode { UNKNOWN, SSE, PLAIN }

    /** 解析响应体：SSE 时逐块累加，返回整段 JSON 时退化为普通解析。 */
    private suspend fun readStreamBody(
        body: ResponseBody,
        onProgress: (GenerationProgress) -> Unit,
    ): Completion {
        val source = body.source()
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val eventBuffer = StringBuilder()
        val plainBody = StringBuilder()
        val snippet = StringBuilder()
        var finishReason = ""
        var model = ""
        var mode = BodyMode.UNKNOWN
        var done = false

        val startNanos = System.nanoTime()
        var lastEmitNanos = startNanos
        var lastChars = 0
        var lastStage = ""

        fun emit(force: Boolean) {
            val now = System.nanoTime()
            val chars = content.length + reasoning.length
            // 阶段切换（思考中 → 生成中）与首个增量立即上报，保证文案不滞后
            val stage = if (content.isEmpty()) "思考中" else "生成中"
            val stageChanged = stage != lastStage
            val firstDelta = lastChars == 0 && chars > 0
            if (!force && !stageChanged && !firstDelta && chars == lastChars) return
            if (!force && !stageChanged && !firstDelta &&
                chars - lastChars < 400 && now - lastEmitNanos < EMIT_INTERVAL_NANOS
            ) {
                return
            }
            lastEmitNanos = now
            lastChars = chars
            lastStage = stage
            onProgress(
                GenerationProgress(
                    contentChars = content.length,
                    reasoningChars = reasoning.length,
                    elapsedMs = (now - startNanos) / 1_000_000,
                    contentTail = content.takeLast(PREVIEW_CHARS).toString(),
                    reasoningTail = reasoning.takeLast(PREVIEW_CHARS).toString(),
                )
            )
        }

        fun applyEvent(raw: String) {
            if (raw.isBlank()) return
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
            val choice = json.optJSONArray("choices")?.optJSONObject(0)
            val fr = choice?.let { jsonText(it, "finish_reason") }.orEmpty()
            if (fr.isNotBlank()) finishReason = fr
            val modelName = jsonText(json, "model")
            if (modelName.isNotBlank()) model = modelName
            val delta = choice?.optJSONObject("delta") ?: choice?.optJSONObject("message")
            if (delta != null) {
                val text = jsonText(delta, "content")
                val thought = jsonText(delta, "reasoning_content")
                if (text.isNotEmpty()) content.append(text)
                if (thought.isNotEmpty()) reasoning.append(thought)
            }
        }

        while (!done) {
            currentCoroutineContext().ensureActive()
            val line = source.readUtf8Line() ?: break

            if (mode == BodyMode.UNKNOWN) {
                if (line.isBlank()) continue
                val trimmedStart = line.trimStart()
                mode = if (
                    trimmedStart.startsWith("data:") ||
                    trimmedStart.startsWith("event:") ||
                    trimmedStart.startsWith(":")
                ) BodyMode.SSE else BodyMode.PLAIN
                if (mode == BodyMode.PLAIN) {
                    plainBody.append(line)
                    continue
                }
            }

            if (mode == BodyMode.PLAIN) {
                plainBody.append('\n').append(line)
                continue
            }

            val trimmed = line.trimEnd()
            when {
                trimmed.isBlank() -> {
                    if (eventBuffer.isNotEmpty()) {
                        applyEvent(eventBuffer.toString())
                        eventBuffer.setLength(0)
                    }
                }

                trimmed.startsWith(":") -> Unit // keep-alive 注释

                trimmed.startsWith("data:") -> {
                    val payload = trimmed.removePrefix("data:").trimStart()
                    if (payload == "[DONE]") {
                        done = true
                    } else if (payload.isNotEmpty()) {
                        if (eventBuffer.isNotEmpty()) eventBuffer.append('\n')
                        eventBuffer.append(payload)
                    }
                }

                trimmed.startsWith("event:") || trimmed.startsWith("id:") || trimmed.startsWith("retry:") -> Unit

                else -> {
                    // 少数实现会把 JSON 直接按行下发
                    if (eventBuffer.isNotEmpty()) eventBuffer.append('\n')
                    eventBuffer.append(trimmed)
                }
            }
            if (snippet.length < SNIPPET_LIMIT) snippet.append(trimmed).append('\n')
            emit(force = false)
        }

        if (mode == BodyMode.SSE && eventBuffer.isNotEmpty()) applyEvent(eventBuffer.toString())
        emit(force = true)

        if (mode == BodyMode.PLAIN) {
            return parseCompletion(plainBody.toString())
        }

        return Completion(
            content = content.toString(),
            reasoning = reasoning.toString(),
            finishReason = finishReason,
            model = model,
            rawSnippet = snippet.toString().take(SNIPPET_LIMIT),
        )
    }

    private data class Completion(
        val content: String,
        val reasoning: String,
        val finishReason: String,
        val model: String,
        val rawSnippet: String,
    ) {
        val hasText: Boolean get() = content.isNotBlank() || reasoning.isNotBlank()

        /** 正文优先，为空时回退到思考内容。 */
        val text: String get() = content.ifBlank { reasoning }

        val snippet: String get() = rawSnippet

        val isTruncated: Boolean get() = finishReason.contains("length", ignoreCase = true)
    }

    private fun parseCompletion(body: String): Completion {
        val json = runCatching { JSONObject(body) }.getOrElse {
            throw GenerationException("模型响应不是合法 JSON（HTTP 200）。\n响应片段：${body.take(SNIPPET_LIMIT)}")
        }
        val choice = runCatching { json.getJSONArray("choices").getJSONObject(0) }.getOrNull()
        val message = choice?.optJSONObject("message")
        return Completion(
            content = jsonText(message, "content"),
            reasoning = jsonText(message, "reasoning_content"),
            finishReason = choice?.let { jsonText(it, "finish_reason") }.orEmpty(),
            model = jsonText(json, "model"),
            rawSnippet = body.take(SNIPPET_LIMIT),
        )
    }

    private fun jsonText(obj: JSONObject?, key: String): String {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return ""
        return obj.optString(key).orEmpty()
    }

    private fun emptyResponseError(completion: Completion, attempts: List<String>): GenerationException =
        GenerationException(
            buildString {
                append("模型返回为空（content 与 reasoning_content 均为空，finish_reason=")
                append(completion.finishReason.ifBlank { "未知" })
                append("，model=")
                append(completion.model.ifBlank { "未知" })
                append("）。\n响应片段：")
                append(completion.snippet.ifBlank { "（无内容）" })
                if (completion.isTruncated) {
                    append("\n本次已到达模型服务端输出上限（finish_reason=length），思考内容占满了可用输出长度，正文未能产出。")
                    append("可在「设置」里换用输出上限更大的模型后重试，或简化需求。")
                } else {
                    append("\n可点击重试；若持续为空，可在「设置」里换用其它模型，或简化需求。")
                }
                append(attemptsBlock(attempts))
            }
        )

    private fun truncatedError(
        completion: Completion,
        reason: String,
        attempts: List<String>,
    ): GenerationException =
        GenerationException(
            buildString {
                append("已到达模型服务端输出上限（finish_reason=length）：本次思考 ")
                append(completion.reasoning.length)
                append(" 字、正文 ")
                append(completion.content.length)
                append(" 字，HTML 没有输出完整（解析失败原因：")
                append(reason)
                append("）。")
                append("\n这是模型服务端限制的可用输出长度，不是 App 截断的；可在「设置」里换用输出上限更大的模型后重试，或简化需求。")
                append("\n响应片段：")
                append(completion.snippet)
                append(attemptsBlock(attempts))
            }
        )

    // ---------------------------------------------------------------- prompts

    private fun buildMessages(
        requirement: String,
        previousHtml: String?,
        previousUsesAi: Boolean? = null,
        previousEmoji: String? = null,
        images: List<ImagePayload> = emptyList(),
        fusionDescription: Boolean = false,
    ): JSONArray {
        val fusionNote = if (fusionDescription) {
            """

            这是一次「融合新需求到已有模块」的改造：description 不能只写本次新增的部分，
            必须用一句话概括改造后模块的**整体能力**（原有能力 + 本次新需求），不超过 40 个汉字。
            """
        } else {
            ""
        }
        val system = """
            你是一名资深前端工程师，负责把用户的自然语言需求实现为一个可直接运行的单文件网页功能模块。
            输出必须是**唯一的 JSON 对象**，不要输出任何解释、Markdown 代码块标记或多余文字。

            JSON 结构（五个字段都必须存在）：
            {
              "name": "模块名称，不超过 12 个汉字",
              "description": "一句话说明模块功能，不超过 40 个汉字",
              "emoji": "单个 emoji 字符",
              "html": "完整的 HTML 文档字符串，包含全部内联 CSS 与 JS",
              "usesAI": true 或 false
            }

            emoji 规则：根据模块用途挑 1 个最贴切的 emoji（工具类🧰、清单✅、相册🖼️、日历📅、文档📄、健康💪、财务💰 等）。
            只写这 1 个字符本身，不要写名称、英文单词、括号说明，也不要返回多个 emoji。

            $fusionNote
            对 html 字段的硬性要求：
            1. 必须是完整文档：以 <!DOCTYPE html> 开头，包含 <html>、<head>、<body>，UTF-8 编码，并带有 <meta name="viewport" content="width=device-width, initial-scale=1">。
            2. 样式与脚本优先内联（<style>、<script>）；需要 3D、图表等能力时，允许通过 https 引用可信 CDN 上的库（three.js、d3 等）以及字体、图片。禁止 http、file:// 与不可信来源。
               模块运行在 WebView 中，https 子资源可以正常加载；但页面导航（点击链接换页）会被宿主拦截，不要依赖跳转。
            3. 移动端优先，适配手机竖屏；界面美观、留白合理、可点击区域足够大；使用支持深色模式的配色（prefers-color-scheme）。
            4. 与屏幕高度相关的布局必须用宿主注入的 CSS 变量：全屏容器、底部弹出面板统一写 height: var(--app-vh, 100vh)；
               贴底元素用 bottom: 0，需要避开底部安全区时用 bottom: var(--app-safe-bottom, 0px)。
               不要使用 100dvh、100lvh、100svh，它们在不同 WebView 版本里与可见区域不一致。
            5. 绝对不要给 position: fixed 元素的祖先设置 transform、filter、will-change 或 contain，
               否则 fixed 会相对该祖先而不是视口定位，把底部面板推到屏幕外；面板出入场动画请直接加在面板自身上。
            6. 功能必须真实可用：交互、计算、状态更新都要真正实现，不要出现「点击无反应」的占位按钮，不要写 TODO。
            7. 需要持久化时优先使用宿主提供的桥接对象 window.native：
               window.native.getItem(key) / window.native.setItem(key, value) / window.native.removeItem(key) / window.native.toast(message)。
               必须做降级判断：(window.native && window.native.getItem) ? 走原生存储 : 走 localStorage，并 try/catch。
            8. 提示用户时优先调用 window.native.toast(...)（不可用时再降级到页面内提示或 alert）。
            9. 单文件体积控制在 100KB 以内，不要写冗长的重复代码；优先精炼实现，避免超出输出长度限制。
               但在旧源码上修改时，以保留已有功能为先，不要为了压缩体积删掉用户已经在用的功能。
            10. 只有当功能确实需要语言理解、生成、总结、翻译、问答等智能能力时，才调用宿主的大模型接口
                window.native.ai；纯计算、纯展示、纯本地的模块一律不要调用，并把 usesAI 设为 false。
                调用了 ai 就把 usesAI 设为 true，否则为 false。
            11. 需要 3D 时优先用 three.js，并使用固定版本的 UMD 经典脚本，不要用 type="module" / import map / import()：
                部分系统 WebView 不支持 ES 模块，type="module" 的整段脚本会被跳过。
                <script src="https://cdn.jsdelivr.net/npm/three@0.149.0/build/three.min.js"></script>
                必须实现下载重试：按 jsDelivr、unpkg、BootCDN、staticfile 四条线路依次尝试（统一用 three@0.149.0 的 UMD 版），
                用 <script> 的 onload/onerror 判断，加载后检查 window.THREE && THREE.WebGLRenderer 是否存在；
                单次 8 秒超时，全部线路失败后从头再试 1 轮，仍失败就显示可见错误和「重试」按钮，不能白屏或一直转圈。
                导出成单文件在普通浏览器里打开时也要同样可用。
                远程脚本与模块页面同处一个 JS 环境，只能引用可信 CDN，不要加载拼接出来的未知外链。
                控制台出现 `THREE.WebGLProgram: Shader Error` 或上下文丢失时，必须显示可见错误和重试入口。
            12. 全屏/3D 模块的根容器高度必须用 html,body{height:100%} + 根容器 height:100% 打底，
                可以再加 min-height:var(--app-vh,100%) 增强；不要把整页高度只写成 height:var(--app-vh)：
                宿主变量即使已定义也可能短暂为 0（var() 的兜底只对「未定义」生效），会把画布压成 0 高，
                页面只剩背景色。canvas 必须显式写 CSS 宽高（100%/100%）；WebGL 上下文创建失败、
                画布尺寸为 0 或初始化抛错时，必须在可见区域显示具体原因和重试入口，不能只留背景色。

            【大模型接口契约】需要智能能力时使用，接口由宿主实现，API Key 不会出现在页面里：
            window.native.ai(opts) 返回 Promise，resolve 最终全文，reject 时 e.message 可直接展示。
            opts = {
              messages: [{role: 'user', content: '...'}],   // 或改用 prompt + system
              prompt: '单轮输入文本',
              system: '可选的系统提示',
              images: ['data:image/jpeg;base64,...'],         // 可选，多模态图片，最多 4 张
              stream: true,                                   // 默认 true
              onDelta: function (text) {},                    // 每收到一段就回调
              signal: abortController.signal                  // 可选，用于取消
            }
            图片规则：只能传 data URL（data:image/jpeg|png|webp|gif;base64,...），不能传 http(s) 外链；
            单张压缩后不超过 700KB，宿主会再压到长边 1024px。模型不支持图片时 e.message 会明确说明。
            也可以直接在 messages 里写 OpenAI 多模态数组，两种写法等价：
            messages: [{role:'user', content:[
              {type:'text', text:'图里是什么'},
              {type:'image_url', image_url:{url:'data:image/jpeg;base64,...'}}
            ]}]
            canvas.toDataURL('image/jpeg', 0.8) 的结果可以直接放进 images 数组。
            可照抄的最小示例（输入框 + 按钮 + 流式输出 + 错误提示）：
            <div>
              <input id="q" placeholder="想问点什么">
              <button id="ask">生成</button>
              <div id="out"></div>
              <p id="err" style="color:#c0392b"></p>
            </div>
            <script>
            document.getElementById('ask').onclick = function () {
              var out = document.getElementById('out');
              var err = document.getElementById('err');
              var q = document.getElementById('q').value.trim();
              if (!q) { err.textContent = '请先输入内容'; return; }
              if (!window.native || !window.native.ai) {
                err.textContent = '此功能需在模块工坊中运行';
                return;
              }
              out.textContent = '';
              err.textContent = '';
              window.native.ai({
                prompt: q,
                onDelta: function (t) { out.textContent += t; }
              }).then(function (full) {
                out.textContent = full;
              }).catch(function (e) {
                err.textContent = e.message;
              });
            };
            </script>
            注意：接口不可用（例如导出的单文件在浏览器里打开）时必须显示「此功能需在模块工坊中运行」，不要留白或报错崩溃。

            【运行环境能力】模块运行在 App 的 WebView 中，以下能力可用：
            - 外链加载：https 的脚本、样式、字体、图片可以加载（three.js 等 CDN 库可用）；http 会被拦截；点击链接换页的导航会被拦截，不会替换模块页面。
            - 文件选择：<input type="file">（支持 multiple 与 accept 过滤）；<input type="file" accept="image/*" capture> 会调起系统相机拍照。
            - 摄像头/麦克风：navigator.mediaDevices.getUserMedia({video:true}) 或 ({audio:true})，首次使用由 App 向用户申请系统权限。
            - 语音朗读：直接使用标准 Web Speech API 即可（window.speechSynthesis、new SpeechSynthesisUtterance(text)、speak/cancel）。
              App 的 WebView 已由宿主注入等价实现并映射到系统 TTS，getVoices() 至少提供 zh-CN；
              仍要保留能力检测与失败提示，不要在 synth/speak 不存在时白屏或静默失败。
            - 音视频：<audio> / <video> 可直接播放，无需用户再次点击（宿主已关闭手势限制）；<video> 支持全屏与横竖屏。
              资源优先用内嵌 data/blob 或 https 链接；http 会被拦截。离开模块页时宿主会自动暂停播放，模块不要依赖后台继续出声。
            - 定位：navigator.geolocation.getCurrentPosition / watchPosition，同样需要用户授权。
            这些能力都取决于用户是否授权：被拒绝或不可用时，必须在界面上给出明确提示并保持页面可用，不能白屏、不能卡住等待。
            - 剪贴板：读写系统剪贴板用宿主桥 window.native.clipboard.readText() / writeText(text)，返回 Promise：
              读取 resolve 当前文本（可能为空串），写入 resolve 写入的文本；失败 reject，e.message 可直接展示。
              读操作只在 App 前台可用，后台或系统拒绝时会 reject 并说明原因，必须 try/catch 并给出可见提示。
              不要依赖 navigator.clipboard：WebView 没有 clipboard-read 的授权入口，readText 会被系统拒绝；
              document.execCommand('copy') 只在有选区且由用户手势触发时可用，也不要用它读剪贴板。
            - 下载/保存：<a download>、blob: 链接与 `window.native.saveFile` 都可用，宿主会弹出系统「保存文件」对话框。
              window.native.saveFile({ name, mime, dataUrl | base64 | text | blob }) 返回 Promise：
              保存成功 resolve（可拿到保存文件名），用户取消时 reject 且 e.name === 'AbortError'，
              其它失败 reject 并带可读 message。大文件会自动分片传输。
              http/https 外链在模块内被禁止下载，会返回明确错误，不要依赖它。
            导出的单文件在普通浏览器里打开时，CDN 外链仍可正常加载；宿主能力（拍照临时文件、权限申请）不存在，文件选择/拍照/定位可能失败：
            使用前先做能力检测（如 navigator.mediaDevices、navigator.geolocation、input 的 click 结果），失败时提示「该功能需要在模块工坊中使用」。
          """.trimIndent()

        val userText = buildString {
            if (images.isNotEmpty()) {
                appendLine("本次请求附带了 ${images.size} 张参考图片（用户上传的截图/照片）。")
                appendLine("请先理解图片里的内容、文字与界面结构，再据此实现需求；不要凭空编造图片里没有的信息。")
                appendLine()
            }
            appendLine("需求：")
            appendLine(requirement.trim())
            if (previousUsesAi != null) {
                appendLine()
                appendLine(
                    if (previousUsesAi) {
                        "该模块当前使用了 window.native.ai 大模型能力；如果新需求仍然需要智能能力，请继续使用，保持 usesAI=true。"
                    } else {
                        "该模块当前没有使用大模型能力；除非新需求明确需要智能能力，否则不要引入 window.native.ai，保持 usesAI=false。"
                    }
                )
            }
            if (!previousEmoji.isNullOrBlank()) {
                appendLine()
                appendLine("该模块当前的图标 emoji 是「$previousEmoji」；除非用户在新需求里明确要求更换图标，否则 emoji 字段沿用「$previousEmoji」。")
            }
            if (!previousHtml.isNullOrBlank()) {
                // 整段旧源码原样传入（详见 PreviousHtmlPolicy）：按字符截断会砍掉末尾的脚本，导致旧功能静默丢失
                val previous = PreviousHtmlPolicy.prepare(previousHtml)
                appendLine()
                appendLine("这是该模块当前的 HTML 源码，请在它基础上按上面的需求进行修改，保留仍然合理的结构与样式：")
                appendLine("<current_html>")
                appendLine(previous.text)
                appendLine("</current_html>")
                appendLine("修改约定：在旧源码上做最小必要修改，不要整体重写；旧源码里已经能用、新需求没有要求改动的功能必须原样保留；")
                appendLine("不要为了压缩体积删减已有功能，需要腾出长度时优先清理无用注释与重复代码。")
            }
            appendLine()
            append("请直接输出符合约定结构的 JSON 对象。")
        }

        return JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", system)
                }
            )
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", VisionMessages.userContent(userText, images))
                }
            )
        }
    }

    /** JSON 不合法时的修复请求：只让模型做格式转换，不再改功能。 */
    private fun buildRepairMessages(raw: String): JSONArray {
        val system = """
            你是一个 JSON 格式修复器。用户会给你一段大模型的原始输出，你需要把它转换为唯一的 JSON 对象。
            只输出 JSON 本身，不要解释，不要 Markdown 代码块标记。

            JSON 结构（五个字段都必须存在）：
            {"name": "模块名称，不超过 12 个汉字", "description": "一句话说明功能，不超过 40 个汉字", "emoji": "单个 emoji 字符，缺失时填 🧩", "html": "完整的 HTML 文档字符串", "usesAI": true 或 false（原样保留，缺失时按 html 里是否调用 window.native.ai 判断）}

            规则：
            1. html 字段必须是完整的 HTML 文档字符串（以 <!DOCTYPE html> 开头），保留原始代码内容，不要删减功能。
            2. JSON 字符串中的换行、引号必须正确转义，不要输出尾随逗号。
            3. 如果原始输出里已经包含 HTML 代码（即使它没有放在 JSON 里），也要把它完整地放进 html 字段。
          """.trimIndent()

        val userText = buildString {
            appendLine("请把下面的原始输出修复为约定的 JSON：")
            appendLine("<<<")
            appendLine(RepairInput.cut(raw))
            appendLine(">>>")
            append("只输出 JSON。")
        }

        return JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", system)
                }
            )
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", userText)
                }
            )
        }
    }

    // ---------------------------------------------------------------- parsing

    internal sealed interface ParseOutcome {
        data class Ok(val module: GeneratedModule) : ParseOutcome
        data class Fail(val reason: String) : ParseOutcome
    }

    /** 解析失败时抛 GenerationException（供单测与旧调用方使用）。 */
    internal fun parse(content: String): GeneratedModule = when (val outcome = parseOutcome(content)) {
        is ParseOutcome.Ok -> outcome.module
        is ParseOutcome.Fail -> throw GenerationException("模型返回结果无法解析：${outcome.reason}，请点击重试。")
    }

    internal fun parseOutcome(content: String): ParseOutcome {
        val jsonText = extractJsonObject(content)
            ?: return ParseOutcome.Fail("输出里没有找到 JSON 对象")

        val obj = runCatching { JSONObject(jsonText) }.getOrElse {
            runCatching { JSONObject(sanitizeJson(jsonText)) }.getOrElse {
                return ParseOutcome.Fail("JSON 语法不合法")
            }
        }

        val html = firstNonBlank(obj, "html", "indexHtml", "index_html", "code", "content", "htmlContent")
            ?: return ParseOutcome.Fail("JSON 里缺少 html 字段")

        val cleaned = normalizeHtml(html)
        if (cleaned.length < 80) {
            return ParseOutcome.Fail("html 字段内容过短（${cleaned.length} 字符）")
        }
        // 半截 HTML（服务端输出上限/网络中断）绝不能当成果落库：宁可报错让用户重试
        if (!HtmlCompleteness.isComplete(cleaned)) {
            return ParseOutcome.Fail("HTML 不完整（缺少 </html> 结束标记或脚本/样式标签未闭合，可能被截断）")
        }

        val name = firstNonBlank(obj, "name", "moduleName", "title")?.trim().orEmpty()
            .ifBlank { "未命名模块" }
        val description = firstNonBlank(obj, "description", "desc", "summary")?.trim().orEmpty()
        val emoji = com.moduleforge.app.data.ModuleEmoji.sanitize(
            firstNonBlank(obj, "emoji", "icon", "logo")
        )

        return ParseOutcome.Ok(
            GeneratedModule(
                name = name.take(com.moduleforge.app.data.ModuleLimits.NAME_LENGTH),
                description = description.take(
                    com.moduleforge.app.data.ModuleLimits.GENERATED_DESCRIPTION_LENGTH
                ),
                html = cleaned,
                usesAI = obj.optBoolean("usesAI", false) || cleaned.contains("native.ai"),
                emoji = emoji,
            )
        )
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val v = obj.opt(k)
            if (v is String && v.isNotBlank()) return v
        }
        return null
    }

    /** 从可能包含 Markdown 围栏、前后说明文字的内容里，提取第一个完整的 JSON 对象。 */
    internal fun extractJsonObject(raw: String): String? {
        val text = raw.replace("\r\n", "\n")
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val c = text[i]
            if (start < 0) {
                if (c == '{') {
                    start = i
                    depth = 1
                }
                continue
            }
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** 容错修复：去掉尾随逗号、转义字符串内未转义的换行/制表符。 */
    internal fun sanitizeJson(text: String): String {
        val sb = StringBuilder(text.length + 16)
        var inString = false
        var escaped = false
        for (c in text) {
            if (inString) {
                when {
                    escaped -> {
                        sb.append(c)
                        escaped = false
                    }
                    c == '\\' -> {
                        sb.append(c)
                        escaped = true
                    }
                    c == '"' -> {
                        sb.append(c)
                        inString = false
                    }
                    c == '\n' -> sb.append("\\n")
                    c == '\r' -> sb.append("\\r")
                    c == '\t' -> sb.append("\\t")
                    else -> sb.append(c)
                }
            } else {
                if (c == '"') inString = true
                sb.append(c)
            }
        }
        return sb.toString().replace(Regex(",(\\s*[}\\]])"), "$1")
    }

    internal fun normalizeHtml(raw: String): String {
        var html = raw.trim()
        if (html.startsWith("```")) {
            html = html.substringAfter('\n', html).substringBeforeLast("```").trim()
        }
        if (!html.contains('\n') && html.contains("\\n")) {
            html = html.replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"")
        }
        val lower = html.lowercase()
        val isDocument = lower.contains("<!doctype") || lower.contains("<html")
        if (!isDocument) {
            html = wrapFragment(html)
        } else if (!lower.contains("<html")) {
            html = wrapFragment(html)
        }
        return html
    }

    private fun wrapFragment(fragment: String): String = """
        <!DOCTYPE html>
        <html lang="zh-CN">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
        body{margin:0;padding:16px;font-family:-apple-system,"PingFang SC","Microsoft YaHei",sans-serif;background:#111318;color:#e8eaf1}
        </style>
        </head>
        <body>
        $fragment
        </body>
        </html>
    """.trimIndent()

    private companion object {
        const val SNIPPET_LIMIT = 300
        const val PREVIEW_CHARS = 600
        const val CONNECT_TIMEOUT_SECONDS = 30L
        /** 不限制生成时长，但两次收到数据之间超过该值就判定卡住。 */
        const val READ_TIMEOUT_SECONDS = 300L
        const val WRITE_TIMEOUT_SECONDS = 60L
        const val EMIT_INTERVAL_NANOS = 120_000_000L

        /** 匹配只是判断，不需要等上几分钟：超时后直接让用户选择重试或生成。 */
        const val MATCH_TIMEOUT_MS = 45_000L

        /** 这些状态码配合「图片」关键词才判定为模型不支持多模态。 */
        val IMAGE_REJECT_CODES = setOf(400, 404, 415, 422)

        /** 服务端拒绝联网搜索参数时的报错关键字。 */
        val SEARCH_HINTS = listOf("enable_search", "search_options", "search_strategy", "web_search", "search")
    }
}
