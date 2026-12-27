package app.charlist.android

import android.app.Service
import android.content.*
import android.os.*
import app.charlist.model.*
import app.charlist.platform.BoundedLuaRuntime
import kotlinx.serialization.encodeToString
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException

/** No permissions or shared application memory: each script uses a disposable isolated process. */
class LuaService : Service() {
    override fun onBind(intent: Intent?): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == 2) { Process.killProcess(Process.myPid()); return true }
            if (code != 1) return super.onTransact(code, data, reply, flags)
            val response = try {
                val json = requireNotNull(data.readString())
                require(json.length <= 256 * 1024)
                val request = AppJson.decodeFromString<LuaRequest>(json)
                LuaResponse(result = BoundedLuaRuntime().execute(request.source, request.values))
            } catch (e: Throwable) { LuaResponse(error = (e.message ?: "Ошибка Lua").take(1000)) }
            reply?.writeString(AppJson.encodeToString(response))
            return true
        }
    }
}

class AndroidLuaRuntime(
    private val context: Context,
    private val executionTimeoutMillis: Long = 4000,
) : ScriptRuntime {
    init { require(executionTimeoutMillis > 0) }
    override fun execute(source: String, values: Map<String, Double>): ScriptResult {
        require(Looper.myLooper() != Looper.getMainLooper()) { "Lua нельзя запускать в UI-потоке" }
        val connected = CountDownLatch(1)
        val died = CountDownLatch(1)
        val deathRecipient = IBinder.DeathRecipient { died.countDown() }
        var binder: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) { binder = service; connected.countDown() }
            override fun onServiceDisconnected(name: ComponentName?) { connected.countDown() }
            override fun onNullBinding(name: ComponentName?) { connected.countDown() }
            override fun onBindingDied(name: ComponentName?) { connected.countDown(); died.countDown() }
        }
        val intent = Intent(context, LuaService::class.java)
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) { "Не удалось запустить изолированный Lua" }
        val executor = Executors.newSingleThreadExecutor()
        try {
            check(connected.await(4, TimeUnit.SECONDS)) { "Lua: превышено время запуска" }
            val remote = requireNotNull(binder) { "Lua-процесс недоступен" }
            remote.linkToDeath(deathRecipient, 0)
            val result = executor.submit<ScriptResult> {
                val data = Parcel.obtain(); val reply = Parcel.obtain()
                try {
                    data.writeString(AppJson.encodeToString(LuaRequest(source, values)))
                    check(remote.transact(1, data, reply, 0)) { "Ошибка Lua-процесса" }
                    val response = AppJson.decodeFromString<LuaResponse>(requireNotNull(reply.readString()))
                    require(response.error == null) { response.error.orEmpty() }
                    requireNotNull(response.result)
                } finally { data.recycle(); reply.recycle() }
            }
            return try { result.get(executionTimeoutMillis, TimeUnit.MILLISECONDS) }
            catch (e: TimeoutException) { result.cancel(true); throw IllegalStateException("Lua: превышено время выполнения", e) }
            catch (e: ExecutionException) { throw IllegalStateException(e.cause?.message ?: "Ошибка Lua-процесса", e.cause) }
        } finally {
            runCatching {
                val parcel = Parcel.obtain()
                try { binder?.transact(2, parcel, null, IBinder.FLAG_ONEWAY) } finally { parcel.recycle() }
            }
            try {
                // Do not hand the next execution a binder belonging to a process being killed.
                if (binder != null) died.await(2, TimeUnit.SECONDS)
                runCatching { binder?.unlinkToDeath(deathRecipient, 0) }
            } finally {
                context.unbindService(connection)
                context.stopService(intent)
                executor.shutdownNow()
            }
        }
    }
}
