package com.mgxd.mirror.network

import android.content.Context
import android.util.Log
import com.mgxd.mirror.worker.MirrorRepositoryProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 局域网共享聊天服务（条目 N2）。
 *
 * 极简 HTTP 服务（不引入任何第三方框架）：
 * - `GET  /`            返回聊天页面
 * - `POST /send`        {name, text} 提交一条访客消息（立即返回，AI 异步生成）
 * - `GET  /poll?since=` 返回新消息 + "正在输入"状态
 *
 * 安全策略：
 * - 只监听局域网，网页端无隐私数据（提示词里不含记忆库/日程）
 * - 请求体限制 64KB，读取超时 15s，异常不外泄
 */
class LanChatServer(
    context: Context,
    private val port: Int = DEFAULT_PORT
) {

    private val appContext = context.applicationContext
    private val repo get() = MirrorRepositoryProvider.get(appContext)

    private val running = AtomicBoolean(false)
    @Volatile
    private var thinking = false

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val isRunning: Boolean get() = running.get()

    /** @return 是否启动成功（端口被占用等会返回 false） */
    fun start(): Boolean {
        if (running.get()) return true
        return try {
            serverSocket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
            running.set(true)
            acceptThread = Thread { acceptLoop() }.apply {
                name = "lan-chat-accept"
                isDaemon = true
                start()
            }
            Log.d(TAG, "局域网共享已启动，端口 $port")
            true
        } catch (e: Exception) {
            Log.e(TAG, "启动失败", e)
            running.set(false)
            try {
                serverSocket?.close()
            } catch (ignored: Exception) {
            }
            serverSocket = null
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (ignored: Exception) {
        }
        serverSocket = null
        acceptThread = null
        Log.d(TAG, "局域网共享已停止")
    }

    private fun acceptLoop() {
        while (running.get()) {
            val socket = try {
                serverSocket?.accept()
            } catch (e: Exception) {
                break
            } ?: break
            Thread { handleSafely(socket) }.apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handleSafely(socket: Socket) {
        try {
            socket.use { handle(it) }
        } catch (e: Exception) {
            Log.w(TAG, "请求处理异常：${e.message}")
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 15_000
        val input = BufferedInputStream(socket.getInputStream())

        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val rawPath = parts[1]

        // 读完请求头
        var contentLength = 0
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                if (key == "content-length") contentLength = value.toIntOrNull() ?: 0
            }
        }

        val path = rawPath.substringBefore('?')
        val query = if (rawPath.contains('?')) rawPath.substringAfter('?') else ""

        when {
            method == "GET" && (path == "/" || path == "/index.html") ->
                respond(socket, "200 OK", "text/html; charset=utf-8", renderPage().toByteArray(Charsets.UTF_8))

            method == "POST" && path == "/send" -> {
                val body = readBody(input, contentLength)
                val json = handleSend(body)
                respondJson(socket, json)
            }

            method == "GET" && path == "/poll" -> {
                val since = query.split('&')
                    .firstOrNull { it.startsWith("since=") }
                    ?.substringAfter("since=")
                    ?.toLongOrNull() ?: 0L
                respondJson(socket, handlePoll(since))
            }

            else -> respond(socket, "404 Not Found", "text/plain; charset=utf-8", "Not Found".toByteArray())
        }
    }

    /** 生成聊天页面（把「另一个我」的昵称注入进去） */
    private fun renderPage(): String {
        val name = try {
            runBlocking { repo.getProfile() }.mirrorName.ifBlank { "另一个我" }
        } catch (e: Exception) {
            "另一个我"
        }
        val safe = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return CHAT_PAGE.replace("__MIRROR_NAME__", safe)
    }

    /** 收到访客消息：立即返回，回复在后台生成 */
    private fun handleSend(body: String): String {
        val obj = try {
            JSONObject(body)
        } catch (e: Exception) {
            return """{"ok":false,"error":"bad_json"}"""
        }
        val name = obj.optString("name", "访客").trim().ifBlank { "访客" }.take(12)
        val text = obj.optString("text", "").trim().take(500)
        if (text.isBlank()) return """{"ok":false,"error":"empty"}"""

        thinking = true
        scope.launch {
            try {
                repo.sendGuestMessage(name, text)
            } catch (e: Exception) {
                Log.w(TAG, "访客消息处理失败：${e.message}")
            } finally {
                thinking = false
            }
        }
        return """{"ok":true}"""
    }

    /** 轮询新消息 + 输入状态 */
    private fun handlePoll(sinceId: Long): String {
        val messages = try {
            runBlocking { repo.getGuestMessagesSince(sinceId) }
        } catch (e: Exception) {
            emptyList()
        }
        val arr = JSONArray()
        var last = sinceId
        messages.forEach { m ->
            last = maxOf(last, m.id)
            val isGuest = m.sender == "guest"
            val name = if (isGuest) {
                m.content.substringAfter("[", "").substringBefore("]", "")
            } else ""
            val text = if (isGuest) m.content.substringAfter("] ", m.content) else m.content
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("who", if (isGuest) "guest" else "mirror")
                put("name", name)
                put("text", text)
                put("ts", m.timestamp)
            })
        }
        return JSONObject().apply {
            put("typing", thinking)
            put("last", last)
            put("messages", arr)
        }.toString()
    }

    // ---------------- HTTP 基础 ----------------

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun readBody(input: InputStream, length: Int): String {
        if (length <= 0) return ""
        val safeLen = minOf(length, 64 * 1024)
        val buffer = ByteArray(safeLen)
        val out = ByteArrayOutputStream(safeLen)
        var read = 0
        while (read < safeLen) {
            val n = input.read(buffer, 0, safeLen - read)
            if (n <= 0) break
            out.write(buffer, 0, n)
            read += n
        }
        return out.toString("UTF-8")
    }

    private fun respondJson(socket: Socket, body: String) {
        respond(socket, "200 OK", "application/json; charset=utf-8", body.toByteArray(Charsets.UTF_8))
    }

    private fun respond(socket: Socket, status: String, contentType: String, body: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = socket.getOutputStream()
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }

    companion object {
        private const val TAG = "LanChatServer"
        const val DEFAULT_PORT = 8080

        /** 聊天网页（移动端优先，纯原生 JS 轮询） */
        val CHAT_PAGE: String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>和__MIRROR_NAME__聊天</title>
<style>
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  body { margin:0; font-family: -apple-system, "PingFang SC", "Noto Sans CJK SC", sans-serif;
         background:#f6f6f8; color:#1b1b1f; height:100dvh; display:flex; flex-direction:column; }
  header { padding:12px 16px; background:#fff; border-bottom:1px solid #ececf0;
           font-weight:600; display:flex; align-items:center; gap:8px; }
  header small { font-weight:400; color:#8a8a93; font-size:12px; }
  #list { flex:1; overflow-y:auto; padding:12px; display:flex; flex-direction:column; gap:8px; }
  .row { display:flex; }
  .row.me { justify-content:flex-end; }
  .bubble { max-width:78%; padding:9px 12px; border-radius:16px; font-size:15px;
            line-height:1.45; word-break:break-word; white-space:pre-wrap; }
  .me .bubble { background:#3b6ef5; color:#fff; border-bottom-right-radius:4px; }
  .other .bubble { background:#fff; color:#1b1b1f; border-bottom-left-radius:4px; }
  .meta { font-size:11px; color:#9a9aa2; margin:2px 4px 0; }
  #typing { padding:0 16px 6px; font-size:12px; color:#8a8a93; height:18px; }
  footer { padding:8px; background:#fff; border-top:1px solid #ececf0; display:flex; gap:8px; }
  #input { flex:1; border:1px solid #e2e2e8; border-radius:20px; padding:10px 14px;
           font-size:15px; outline:none; background:#fafafc; }
  button { border:none; background:#3b6ef5; color:#fff; border-radius:20px;
           padding:0 18px; font-size:15px; font-weight:500; }
  button:disabled { opacity:.45; }
  #gate { position:fixed; inset:0; background:#f6f6f8; display:flex; flex-direction:column;
          align-items:center; justify-content:center; gap:14px; padding:32px; }
  #gate h2 { margin:0; font-size:18px; }
  #gate p { margin:0; color:#8a8a93; font-size:13px; text-align:center; }
  #nick { border:1px solid #e2e2e8; border-radius:12px; padding:12px 14px; font-size:16px;
          width:220px; text-align:center; outline:none; }
  #gate button { height:44px; }
</style>
</head>
<body>

<div id="gate">
  <h2>先告诉我你是谁</h2>
  <p>填个昵称就能开始聊</p>
  <input id="nick" maxlength="12" placeholder="你的昵称">
  <button id="enter">进 入</button>
</div>

<header>__MIRROR_NAME__ <small id="hint">局域网内可直接访问</small></header>
<div id="list"></div>
<div id="typing"></div>
<footer>
  <input id="input" placeholder="说点什么…" autocomplete="off">
  <button id="send">发送</button>
</footer>

<script>
var nick = "";
var lastId = 0;
var busy = false;
// 「另一个我」的名字：从 header 文本读出来，避免把中文名注入 JS 字符串
var MY_NAME = (document.querySelector("header") ? document.querySelector("header").childNodes[0].textContent : "").trim() || "另一个我";

function el(id) { return document.getElementById(id); }

function esc(s) {
  return String(s).replace(/[&<>]/g, function (c) {
    return c === "&" ? "&amp;" : (c === "<" ? "&lt;" : "&gt;");
  });
}

function timeOf(ts) {
  var d = new Date(ts);
  var h = d.getHours(), m = d.getMinutes();
  return (h < 10 ? "0" + h : h) + ":" + (m < 10 ? "0" + m : m);
}

function appendMsg(m) {
  var row = document.createElement("div");
  var mine = (m.who === "guest");
  row.className = "row " + (mine ? "me" : "other");
  var wrap = document.createElement("div");
  var bubble = document.createElement("div");
  bubble.className = "bubble";
  bubble.innerHTML = esc(m.text);
  var meta = document.createElement("div");
  meta.className = "meta";
  meta.textContent = (mine ? "我" : MY_NAME) + " · " + timeOf(m.ts);
  meta.style.textAlign = mine ? "right" : "left";
  wrap.appendChild(bubble);
  wrap.appendChild(meta);
  row.appendChild(wrap);
  el("list").appendChild(row);
  el("list").scrollTop = el("list").scrollHeight;
}

function poll() {
  fetch("/poll?since=" + lastId)
    .then(function (r) { return r.json(); })
    .then(function (data) {
      if (data.messages && data.messages.length) {
        data.messages.forEach(function (m) { appendMsg(m); });
        lastId = data.last || lastId;
      }
      el("typing").textContent = data.typing ? "正在输入中…" : "";
    })
    .catch(function () {
      el("typing").textContent = "连接中断，正在重试…";
    })
    .finally(function () { setTimeout(poll, 900); });
}

function doSend() {
  var text = el("input").value.trim();
  if (!text || busy) return;
  busy = true;
  el("input").value = "";
  el("send").disabled = true;
  fetch("/send", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ name: nick, text: text })
  }).then(function () {
    el("typing").textContent = "正在输入中…";
  }).catch(function () {
    el("typing").textContent = "发送失败，稍后再试";
  }).finally(function () {
    busy = false;
    el("send").disabled = false;
    el("input").focus();
  });
}

function enter() {
  var v = el("nick").value.trim();
  if (!v) { el("nick").focus(); return; }
  nick = v;
  try { localStorage.setItem("mirror_nick", v); } catch (e) {}
  el("gate").style.display = "none";
  el("hint").textContent = "你好，" + v;
  poll();
}

el("enter").onclick = enter;
el("send").onclick = doSend;
el("input").addEventListener("keydown", function (e) {
  if (e.key === "Enter") doSend();
});
el("nick").addEventListener("keydown", function (e) {
  if (e.key === "Enter") enter();
});
try {
  var saved = localStorage.getItem("mirror_nick");
  if (saved) { el("nick").value = saved; }
} catch (e) {}
</script>
</body>
</html>
        """.trimIndent()
    }
}