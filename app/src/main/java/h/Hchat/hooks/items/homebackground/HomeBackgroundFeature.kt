package h.Hchat.hooks.items.homebackground

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference

internal class HomeBackgroundFeature : BaseFeature() {
    private val main = Handler(Looper.getMainLooper())
    private var launcher = WeakReference<Activity>(null)
    private val standalone = mutableMapOf<Activity, HomeBackgroundWindow>()
    private val deep = mutableMapOf<Activity, DeepBackgroundWindow>()
    private var page: HomeBackgroundWindow? = null
    private val update = Runnable { configure() }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        main.removeCallbacks(update)
        main.post(update)
    }
    @Volatile private var closed = false

    override fun featureId() = ID
    override fun name() = "自定义背景"
    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(object : SimpleFeatureSettingsProvider(
            ID, name(), "设置首页、聊天、朋友圈及详情页背景", FeatureSettingsProvider.CATEGORY_PRACTICAL
        ) {})
    }

    override fun onFeatureInstall(context: FeatureContext) {
        closed = false
        val bottom = context.hostClassLoader().loadClass("com.tencent.mm.ui.LauncherUIBottomTabView")
        val method = bottom.getDeclaredMethod("setTo", Int::class.javaPrimitiveType)
        HookRegistry.get().hook(method, XposedInterface.Hooker { chain ->
            val value = chain.proceed()
            val bar = chain.thisObject as? View
            val index = chain.args.firstOrNull() as? Int
            if (bar != null && index != null) page?.selected(bar, index)
            value
        })
        val list = context.hostClassLoader().loadClass("com.tencent.mm.ui.conversation.ConversationListView")
        val draw = list.getDeclaredMethod("dispatchDraw", Canvas::class.java)
        HookRegistry.get().hook(draw, XposedInterface.Hooker { chain ->
            val view = chain.thisObject as ViewGroup
            val canvas = chain.args[0] as Canvas
            page?.drawConversationBackdrop(view, canvas)
            chain.proceed()
        })
        trackSubscription(WeChatApis.lifecycle()?.subscribe { event ->
            if (closed) return@subscribe
            if (event.isDestroy) deep.remove(event.activity)?.close()
            if (event.isResume && DeepBackgroundWindow.slot(event.activity) != null) {
                configureDeep(event.activity)
                return@subscribe
            }
            if (event.activityName == CHATTING_UI) {
                if (event.isResume) {
                    standalone.getOrPut(event.activity) { HomeBackgroundWindow(event.activity, standaloneChat = true) }
                    configure()
                }
                if (event.isDestroy) standalone.remove(event.activity)?.close()
                return@subscribe
            }
            if (event.activityName != LAUNCHER) return@subscribe
            if (event.isResume) attach(event.activity)
            if (event.isPause && launcher.get() === event.activity) page?.setForeground(false)
            if (event.isDestroy && launcher.get() === event.activity) detach()
        })
        HomeBackgroundStore.prefs(context.hostContext()).registerOnSharedPreferenceChangeListener(listener)
        main.post(update)
    }

    private fun attach(activity: Activity) {
        if (launcher.get() !== activity) detach()
        launcher = WeakReference(activity)
        page?.setForeground(true)
        configure()
    }

    private fun configureDeep(activity: Activity) {
        val slot = DeepBackgroundWindow.slot(activity) ?: return
        val sp = HomeBackgroundStore.prefs(activity)
        val opacity = sp.getInt(HomeBackgroundStore.OPACITY, HomeBackgroundStore.DEFAULT_OPACITY).coerceIn(0, 100)
        val names = HomeBackgroundStore.images(sp)
        val hasImage = if (slot == HomeBackgroundStore.paymentIndex)
            listOf(slot, HomeBackgroundStore.walletIndex, HomeBackgroundStore.collectIndex).any { names[it].isNotEmpty() }
        else names[slot].isNotEmpty()
        if (!hasImage || opacity == 0 || !sp.getBoolean(HomeBackgroundStore.ENABLED, false)) {
            deep.remove(activity)?.close()
        } else deep.getOrPut(activity) { DeepBackgroundWindow(activity, slot) }.configure(names, opacity)
    }

    private fun configure() {
        if (closed) return
        val context = context() ?: return
        val sp = HomeBackgroundStore.prefs(context.hostContext())
        val names = HomeBackgroundStore.images(sp)
        val opacity = sp.getInt(HomeBackgroundStore.OPACITY, HomeBackgroundStore.DEFAULT_OPACITY).coerceIn(0, 100)
        val enabled = sp.getBoolean(HomeBackgroundStore.ENABLED, false) && opacity > 0
        val selected = if (enabled) names else emptyList()
        val current = WeChatApis.currentActivity()?.currentActivity()
        deep.keys.toList().forEach(::configureDeep)
        if (current != null && current !in deep && !current.isDestroyed && !current.isFinishing) configureDeep(current)
        if (current != null && current.javaClass.name == CHATTING_UI && !current.isFinishing && !current.isDestroyed) {
            standalone.getOrPut(current) { HomeBackgroundWindow(current, standaloneChat = true) }
        }
        standalone.values.forEach { it.configure(selected, opacity) }
        // Feature installation can finish after the first LauncherUI.onResume.
        val activity = launcher.get() ?: runCatching {
            context.hostClassLoader().loadClass(LAUNCHER).getMethod("getInstance").invoke(null) as? Activity
        }.getOrNull() ?: return
        if (activity.isDestroyed || activity.isFinishing) return
        launcher = WeakReference(activity)
        val window = page ?: HomeBackgroundWindow(activity).also { page = it }
        window.configure(selected, opacity)
    }

    private fun detach() {
        page?.close()
        page = null
        launcher.clear()
    }

    override fun onFeatureDestroy(context: FeatureContext) {
        closed = true
        HomeBackgroundStore.prefs(context.hostContext()).unregisterOnSharedPreferenceChangeListener(listener)
        main.removeCallbacks(update)
        val close = Runnable {
            detach()
            standalone.values.forEach { it.close() }
            standalone.clear()
            deep.values.forEach { it.close() }
            deep.clear()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) close.run() else main.post(close)
    }

    companion object {
        const val ID = "home_background"
        private const val CHATTING_UI = "com.tencent.mm.ui.chatting.ChattingUI"
        private const val LAUNCHER = "com.tencent.mm.ui.LauncherUI"
    }
}
