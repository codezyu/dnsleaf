package app.dnsleaf

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class Main : Activity() {
    private val store by lazy { Store.get(this) }
    private val ui = Handler(Looper.getMainLooper())
    private val appearance by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val palette by lazy { palettes[appearance.getInt("palette", 0)] }
    private val ink get() = palette.ink
    private val muted get() = palette.muted
    private val accent get() = palette.accent
    private val tint get() = palette.tint
    private val paper get() = palette.paper
    private val alert get() = palette.alert
    private val surface get() = palette.card
    private val times = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    private var tab = 0
    private var onlyBlocked = false
    private var search = ""
    private var revision = 0
    private lateinit var body: LinearLayout
    private lateinit var nav: LinearLayout
    private lateinit var list: ListView
    private lateinit var stateText: TextView
    private lateinit var subtitle: TextView
    private lateinit var panel: LinearLayout
    private lateinit var power: TextView
    private var raised: Boolean? = null
    private lateinit var total: TextView
    private lateinit var denied: TextView
    private lateinit var ruleCount: TextView
    private lateinit var empty: TextView
    private lateinit var status: TextView
    private val refresh = Runnable { refreshPage() }
    private var visible = false
    private var browsing = false
    private var logsPending = false
    private val refreshLogs = Runnable {
        if (!visible || tab > 1) return@Runnable
        if (tab == 1 && (browsing || list.canScrollVertically(-1))) {
            logsPending = true
        } else {
            logsPending = false
            refreshPage(live = true)
        }
    }
    private val schedule = Runnable {
        if (visible && tab < 2 && !ui.hasCallbacks(refreshLogs)) ui.postDelayed(refreshLogs, 350)
    }

    private fun observeLogs() {
        store.onLogs = if (visible && tab < 2) ({ ui.post(schedule); Unit }) else null
        if (store.onLogs != null) store.finishBatch()
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun View.round(color: Int, radius: Int = 16) {
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    }
    private fun View.pad(x: Int, y: Int) = setPadding(dp(x), dp(y), dp(x), dp(y))
    private fun LinearLayout.add(v: View, h: Int = -2, w: Int = -1, weight: Float = 0f, gap: Int = 0) {
        addView(v, LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply {
            topMargin = dp(gap)
        })
    }
    private fun box(horizontal: Boolean = false) = LinearLayout(this).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (horizontal) gravity = Gravity.CENTER_VERTICAL
    }
    private fun label(value: String, size: Int = 14, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size.toFloat(); setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
    private fun button(value: String, bg: Int = tint, fg: Int = accent, action: () -> Unit) =
        label(value, 15, fg, true).apply {
            gravity = Gravity.CENTER
            round(bg, 14)
            isFocusable = true
            setOnClickListener { action() }
        }
    private fun input(hintText: String, initial: String) = EditText(this).apply {
        hint = hintText; setText(initial); textSize = 16f; setSingleLine(true)
        setTextColor(ink); setHintTextColor(muted); pad(12, 8); round(paper, 10)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI
    }

    override fun onCreate(saved: Bundle?) {
        setTheme(palette.theme)
        super.onCreate(saved)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = paper
        window.navigationBarColor = surface
        val root = box()
        root.setBackgroundColor(paper)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val area = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(area.left, area.top, area.right, area.bottom)
            insets
        }
        body = box().apply { pad(18, 0); clipToPadding = false }
        nav = box(true).apply { pad(12, 8); setBackgroundColor(surface) }
        root.add(body, 0, -1, 1f)
        root.add(nav, 66)
        setContentView(root)
        window.insetsController?.setSystemBarsAppearance(if (palette.dark) 0 else 24, 24)
        search = saved?.getString("search").orEmpty()
        onlyBlocked = saved?.getBoolean("onlyBlocked") ?: false
        showTab(saved?.getInt("tab") ?: if (intent.action == AnalysisService.OPEN_ANALYSIS) 3 else 0)
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("tab", tab)
        out.putString("search", search)
        out.putBoolean("onlyBlocked", onlyBlocked)
        super.onSaveInstanceState(out)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == AnalysisService.OPEN_ANALYSIS) showTab(3)
    }

    private var lastShown: Report? = null
    private var lastBusy = false
    private fun analysisChanged() {
        if (tab == 3 && (lastShown !== ManualAnalysis.report || lastBusy != busy)) showTab(3)
    }

    override fun onStart() {
        super.onStart()
        (application as Baleen).restoreProtection()
        visible = true
        observeLogs()
        store.onChange = { ui.post { if (visible && tab == 0) updateProtection() } }
        ManualAnalysis.onChange = ::analysisChanged
        analysisChanged()
        refreshPage()
    }
    override fun onStop() {
        visible = false
        if (tab != 3) revision++
        store.onLogs = null
        store.onChange = null
        ManualAnalysis.onChange = null
        ui.removeCallbacksAndMessages(null)
        super.onStop()
    }

    private fun showTab(which: Int, options: Boolean = false) {
        ui.removeCallbacks(refresh)
        ui.removeCallbacks(refreshLogs)
        logsPending = false
        browsing = false
        tab = which
        entries = emptyList()
        observeLogs()
        body.removeAllViews()
        nav.removeAllViews()
        val titles = listOf("概览", "查询日志", "规则", "AI 分析")
        for ((i, title) in titles.withIndex()) {
            nav.add(button(title, if (tab == i) tint else surface, if (tab == i) accent else muted) {
                if (tab != i) {
                    if (tab !in listOf(1, 3) || i !in listOf(1, 3)) { search = ""; onlyBlocked = false }
                    showTab(i)
                }
            }, 48, 0, 1f)
        }
        val head = box(true)
        head.add(ImageView(this).apply {
            setImageResource(R.drawable.baleen)
            round(palette.paper, 10)
            clipToOutline = true
        }, 34, 34)
        head.add(label(if (tab == 0) "  " + getString(R.string.app_name) else "  " + titles[tab], 23, ink, true), 60, 0, 1f)
        if (tab == 0) head.add(button("设置", paper) { appSettings() }, 48, 58)
        if (tab == 3) head.add(button("AI 设置", paper) { settings() }, 48, 90)
        else if (tab == 1) head.add(button("分析日志", paper) {
            if (onlyBlocked) Toast.makeText(this, "已拦截的记录不参与分析，请取消「仅拦截」", Toast.LENGTH_SHORT).show()
            else showTab(3, options = true)
        }, 48, 94)
        else head.add(button("＋ 添加规则", paper) { editor() }, 48, 104)
        body.add(head)
        if (tab == 3) {
            revision++
            ManualAnalysis.restore(this)
            lastShown = ManualAnalysis.report
            lastBusy = busy
            if (options) scheduledView = null
            val current = report
            if (current != null && !options) resultPage(current) else analyzePage()
            return
        }
        when (tab) {
            0 -> overview()
            1 -> filters()
            2 -> {
                body.add(label("点按规则编辑或删除，开关可临时停用", 13, muted), 40)
            }
        }
        empty = label("", 15, muted).apply { gravity = Gravity.CENTER }
        list = ListView(this).apply {
            divider = null
            dividerHeight = dp(7)
            clipToPadding = false
            pad(0, 6)
            adapter = Rows()
            if (tab < 2) setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) {
                    browsing = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                    if (!browsing && logsPending && !view.canScrollVertically(-1)) ui.post(refreshLogs)
                }
                override fun onScroll(view: AbsListView, first: Int, visibleCount: Int, count: Int) = Unit
            })
            setOnItemClickListener { _, _, pos, _ ->
                when (val data = entries.getOrNull(pos)) {
                    is Rule -> editor(data)
                    is Lookup -> editor(seed = data.host, origin = store.origin(data.uid))
                }
            }
        }
        val frame = FrameLayout(this)
        frame.addView(empty, -1, -1)
        frame.addView(list, -1, -1)
        body.add(frame, 0, -1, 1f)
        refreshPage()
    }


    private val updates by lazy { Updates(this) }

    override fun onResume() {
        super.onResume()
        if (appearance.getBoolean("hideRecents", false)) setTaskHidden(true)
        updates.resume()
    }

    override fun onPause() {
        updates.pause()
        super.onPause()
    }

    private fun appSettings() {
        val panel = box().apply { pad(18, 12) }
        val dialog = AlertDialog.Builder(this).setTitle("设置")
            .setView(panel).setNegativeButton("关闭", null).create()
        panel.add(button("配色") { dialog.dismiss(); choosePalette() }, 48)
        panel.add(button("AI 设置") { dialog.dismiss(); settings() }, 48, gap = 8)
        panel.add(button("后台运行") { dialog.dismiss(); backgroundSettings() }, 48, gap = 8)
        panel.add(label("蓝鲸 · Baleen    v${updates.installed}", 14, muted), gap = 20)
        val check = button("检查更新", accent, palette.onAccent) {}
        check.setOnClickListener {
            val started = updates.check { release ->
                check.isEnabled = true
                check.text = "检查更新"
                if (dialog.isShowing) {
                    dialog.dismiss()
                    releaseDetails(release)
                }
            }
            if (started) {
                check.isEnabled = false
                check.text = "正在检查…"
            }
        }
        panel.add(check, 48, gap = 8)
        dialog.show()
    }

    private fun setTaskHidden(hidden: Boolean) {
        getSystemService(ActivityManager::class.java).appTasks
            .firstOrNull { it.taskInfo.taskId == taskId }
            ?.setExcludeFromRecents(hidden)
    }

    private fun backgroundSettings() {
        val panel = box().apply { pad(20, 12) }
        val dialog = AlertDialog.Builder(this).setTitle("后台运行")
            .setView(ScrollView(this).apply { addView(panel) }).setNegativeButton("关闭", null).create()
        panel.add(label("开启防护后可以切换应用或锁屏。手动开始的 AI 分析会独立运行，完成后停止。", 15, ink))
        panel.add(Switch(this).apply {
            text = "隐藏最近任务卡片"
            setTextColor(ink)
            textSize = 16f
            isChecked = appearance.getBoolean("hideRecents", false)
            setOnCheckedChangeListener { _, hidden ->
                setTaskHidden(hidden)
                appearance.edit().putBoolean("hideRecents", hidden).apply()
            }
        }, 48, gap = 12)
        panel.add(label("开启后可从桌面图标重新进入蓝鲸。此选项只影响卡片显示。", 13, muted))
        panel.add(label("如果划掉应用后防护中断，可在应用信息中将省电策略设为「无限制」或「不限制」。系统强制停止应用会终止正在运行的任务。", 14, muted), gap = 10)
        panel.add(button("打开应用信息") {
            dialog.dismiss()
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")))
        }, 48, gap = 12)
        panel.add(button("运行通知设置") {
            dialog.dismiss()
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !appearance.getBoolean("askedNotification", false)) {
                appearance.edit().putBoolean("askedNotification", true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
            } else {
                startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }, 48, gap = 8)
        dialog.show()
    }

    private fun releaseDetails(release: Release?) {
        val newer = release?.newerThan(updates.installed) == true
        val title = when {
            release == null -> "无法检查更新"
            !newer -> "当前已是最新版本"
            !release.hasApk -> "新版安装包暂未就绪"
            else -> "发现新版本"
        }
        val panel = box().apply { pad(20, 12) }
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("关闭", null)
            .setNeutralButton("查看发布页") { _, _ ->
                val url = release?.page ?: "https://github.com/codezyu/dnsleaf/releases"
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                    .onFailure { Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show() }
            }.create()
        panel.add(label("当前版本  v${updates.installed}", 15, ink, true))
        if (release == null) {
            panel.add(label("无法连接 GitHub，请稍后重试或查看发布页。", 14, muted), gap = 8)
        } else {
            panel.add(label("最新版本  ${release.tag}", 15, accent, true), gap = 4)
            panel.add(label(release.notes.ifBlank { "暂无更新说明" }, 14, muted), gap = 12)
            if (newer && release.hasApk) {
                panel.add(button("GitHub 直链下载并安装", accent, palette.onAccent) {
                    dialog.dismiss()
                    updates.download(release, false)
                }, 48, gap = 16)
                panel.add(button("加速下载并安装 · GH-Proxy") {
                    dialog.dismiss()
                    updates.download(release, true)
                }, 48, gap = 8)
            }
        }
        dialog.show()
    }

    private fun choosePalette() {
        val options = box().apply { pad(14, 8) }
        val dialog = AlertDialog.Builder(this).setTitle("选择配色")
            .setView(ScrollView(this).apply { addView(options) })
            .setNegativeButton("关闭", null).create()
        palettes.forEachIndexed { index, colors ->
            val option = box(true).apply { round(colors.paper, 14); pad(12, 8) }
            val sample = label("●", 22, colors.accent).apply {
                gravity = Gravity.CENTER
                round(colors.tint, 10)
            }
            option.add(sample, 36, 36)
            option.add(label("   " + colors.title, 16, colors.ink, true), 40, 0, 1f)
            option.add(label(if (colors == palette) "✓ 已选" else "选择", 14, colors.accent, true))
            option.contentDescription = colors.title
            option.setOnClickListener {
                dialog.dismiss()
                if (colors != palette) {
                    appearance.edit().putInt("palette", index).apply()
                    recreate()
                }
            }
            options.add(option, 62, gap = 7)
        }
        dialog.show()
    }

    private fun overview() {
        raised = null
        panel = box().apply {
            pad(19, 18)
            outlineSpotShadowColor = accent
            outlineAmbientShadowColor = accent
        }
        stateText = label("", 25, palette.heading, true)
        subtitle = label("", 14, muted)
        panel.add(stateText)
        panel.add(subtitle, gap = 6)
        power = button("", accent, palette.onAccent) {
            when (LeafVpn.state) {
                LeafVpn.OFF, LeafVpn.CONSENT -> connect()
                else -> stopVpn()
            }
        }
        panel.add(power, 48, gap = 16)
        status = button("停止等待", palette.hero, accent) { stopVpn() }
        panel.add(status, 42)
        body.add(panel, gap = 10)
        val metrics = box(true).apply { round(surface); pad(4, 14) }
        fun metric(title: String, color: Int, dest: Int): TextView {
            val stack = box()
            val text = label("0", 23, color, true).apply { gravity = Gravity.CENTER }
            stack.add(text)
            stack.add(label(title, 13, muted).apply { gravity = Gravity.CENTER }, gap = 3)
            metrics.add(stack, -2, 0, 1f)
            stack.setOnClickListener { onlyBlocked = color == alert; showTab(dest) }
            return text
        }
        total = metric("今日查询", ink, 1)
        denied = metric("今日拦截", alert, 1)
        ruleCount = metric("生效规则", accent, 2)
        body.add(metrics, gap = 12)
        val logHead = box(true)
        logHead.add(label("最近查询", 18, ink, true), 48, 0, 1f)
        logHead.add(button("查看全部 ›", paper) { showTab(1) }, 48, 90)
        body.add(logHead, gap = 5)
    }

    private fun showProtection(active: Boolean) {
        if (raised == active) return
        val animate = raised != null
        raised = active
        val card = if (active) palette.activeCard else surface
        panel.round(card, 24)
        status.round(card, 12)
        stateText.setTextColor(if (active) palette.heading else muted)
        power.round(if (active) palette.activeButton else tint, 14)
        power.setTextColor(if (active) palette.onAccent else accent)
        val lift = if (active) -dp(4).toFloat() else 0f
        val depth = if (active) dp(9).toFloat() else 0f
        panel.animate().cancel()
        if (animate) {
            panel.animate().translationY(lift).z(depth).setDuration(220).start()
        } else {
            panel.translationY = lift
            panel.z = depth
        }
    }

    private fun filters() {
        val bar = box(true)
        val field = input("搜索域名", search)
        field.round(surface)
        field.imeOptions = EditorInfo.IME_ACTION_DONE
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                search = s.toString().trim().lowercase()
                list.setSelection(0)
                ui.removeCallbacks(refresh); ui.postDelayed(refresh, 150)
            }
        })
        bar.add(field, 48, 0, 1f)
        bar.add(CheckBox(this).apply {
            text = "仅拦截"; setTextColor(accent); isChecked = onlyBlocked
            setOnCheckedChangeListener { _, yes -> onlyBlocked = yes; list.setSelection(0); refreshPage() }
        }, 48, 100)
        body.add(bar)
        body.add(logRange("点按记录添加规则") { refreshPage() }, gap = 6)
    }

    private fun logRange(scope: String, onChange: () -> Unit): LinearLayout {
        val row = box(true)
        row.add(label("近 24 小时" + if (scope.isEmpty()) "" else " · $scope", 13, muted), -2, 0, 1f)
        fun caption() = "最新 ${store.logLimit} 条 ▾"
        val edit = button(caption()) {}
        edit.setOnClickListener {
            val form = box().apply { pad(20, 12) }
            val amount = input("日志条数", store.logLimit.toString()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                selectAll()
            }
            form.add(label("查询日志和 AI 分析共用此条数，默认 200 条。", 14, muted))
            form.add(amount, 48, gap = 10)
            val dialog = AlertDialog.Builder(this).setTitle("日志条数").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("应用", null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = amount.text.toString().toIntOrNull()
                if (value == null || value < 1) {
                    amount.error = "请填写正整数"
                } else {
                    store.logLimit = value
                    edit.text = caption()
                    dialog.dismiss()
                    onChange()
                }
            }
        }
        edit.pad(10, 0)
        row.add(edit, 44, -2)
        return row
    }

    private fun connect() {
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, 51)
        else startForegroundService(Intent(this, LeafVpn::class.java))
    }
    override fun onActivityResult(request: Int, result: Int, intent: Intent?) {
        super.onActivityResult(request, result, intent)
        if (request == 51 && result == RESULT_OK) startForegroundService(Intent(this, LeafVpn::class.java))
    }
    private fun stopVpn() {
        startService(Intent(this, LeafVpn::class.java).setAction(LeafVpn.ACTION_STOP))
    }

    private var entries: List<Any> = emptyList()
    private var repeatCounts = IntArray(0)
    private fun setRows(data: List<Any>, message: String) {
        entries = data
        empty.text = message
        empty.visibility = if (data.isEmpty()) View.VISIBLE else View.GONE
        (list.adapter as Rows).notifyDataSetChanged()
    }
    private fun refreshPage(live: Boolean = false) {
        if (!visible || tab == 3) return
        ui.removeCallbacks(refreshLogs)
        val token = ++revision
        if (tab == 2) {
            setRows(store.rules.entries, "还没有规则\n可以从日志中点选域名")
            return
        }
        if (tab == 0) updateProtection()
        loadRows(token, live)
    }

    private fun updateProtection() {
        val state = LeafVpn.state
        showProtection(state == LeafVpn.ON)
        stateText.text = state
        subtitle.text = when {
            state == LeafVpn.RECOVERING -> "正在重新建立本地 DNS 连接"
            state == LeafVpn.REVOKED -> "正在确认是否有其他 VPN 接管"
            state == LeafVpn.PAUSED -> "其他 VPN 正在使用，断开后尝试恢复"
            state == LeafVpn.CONSENT -> "系统需要再次确认本地 VPN 权限"
            state == LeafVpn.ON && LeafVpn.privateDns -> "指定的私人 DNS 可能绕过本地规则"
            state == LeafVpn.ON -> "只处理 DNS 查询，其他流量直连"
            else -> "使用本地 VPN 拦截域名，记录保存在手机上"
        }
        power.text = when (state) {
            LeafVpn.ON, LeafVpn.RECOVERING, LeafVpn.REVOKED -> "停止防护"
            LeafVpn.PAUSED -> "停止等待"
            LeafVpn.CONSENT -> "重新授权"
            else -> "开启防护"
        }
        status.visibility = if (state == LeafVpn.CONSENT) View.VISIBLE else View.GONE
        ruleCount.text = store.rules.enabledCount.toString()
    }

    private fun loadRows(token: Int, live: Boolean) {
        val limit = if (tab == 0) 12 else store.logLimit
        store.load(if (tab == 0) "" else search, tab == 1 && onlyBlocked, limit) { result ->
            runOnUiThread {
                if (revision != token || isDestroyed) return@runOnUiThread
                if (tab == 0) {
                    total.text = result.total.toString()
                    denied.text = result.blocked.toString()
                }
                if (live && (browsing || list.canScrollVertically(-1))) {
                    logsPending = true
                    return@runOnUiThread
                }
                if (live && result.rows == entries) return@runOnUiThread
                repeatCounts = result.repeatCounts
                setRows(result.rows,
                    if (tab == 0) "暂无查询记录\n开启防护后访问一个新网站" else "暂无匹配记录")
            }
        }
    }

    private inner class Rows : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (entries[position] is Rule) 1 else 0
        override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
            val data = entries[position]
            val holder = convert?.tag as? EntryRow ?: EntryRow(data is Rule)
            holder.bind(data, if (data is Lookup) repeatCounts[position] else 0)
            return holder.row
        }
    }

    private inner class EntryRow(rule: Boolean) {
        val row = box(true).apply { round(surface); pad(13, 12) }
        private val name = label("", 15, ink, true)
        private val detail = label("", 12, muted)
        private val switch = if (rule) Switch(this@Main).apply { isFocusable = false } else null
        private val badge = if (rule) null else label("", 12, accent, true).apply { gravity = Gravity.CENTER }
        private val appInfo = if (rule) null else label("", 13, accent, true).apply {
            isFocusable = false
            gravity = Gravity.CENTER
            round(tint, 10)
        }
        private var current: Rule? = null

        init {
            row.tag = this
            val text = box()
            text.add(name)
            text.add(detail, gap = 4)
            if (appInfo != null) text.add(appInfo, 44, gap = 7)
            row.add(text, -2, 0, 1f)
            if (switch != null) {
                name.textSize = 16f
                detail.textSize = 13f
                switch.setOnCheckedChangeListener { _, enabled ->
                    val old = current ?: return@setOnCheckedChangeListener
                    if (old.enabled != enabled) {
                        store.update(old, old.copy(enabled = enabled))
                        refreshPage()
                    }
                }
                row.add(switch, 48, 56)
            } else row.add(requireNotNull(badge), 30, 60)
        }

        fun bind(data: Any, count: Int) {
            when (data) {
                is Lookup -> {
                    name.text = data.host
                    val type = when (data.type) { 1 -> "A"; 28 -> "AAAA"; 65 -> "HTTPS"; else -> "类型 " + data.type }
                    val source = store.origin(data.uid)
                    detail.text = times.format(Instant.ofEpochMilli(data.time)) + "   " + type + "   " + source.label
                    val pkg = source.names.singleOrNull()
                    requireNotNull(appInfo).apply {
                        if (count > 1 && pkg != null) {
                            visibility = View.VISIBLE
                            text = "本页 ${count} 次 · 应用信息 ›"
                            contentDescription = "${source.label}，本页 ${count} 次，打开应用信息"
                            setOnClickListener { openSourceApp(data.uid, pkg) }
                        } else {
                            visibility = View.GONE
                            setOnClickListener(null)
                        }
                    }
                    val resultLabel = when {
                        data.denied -> "已拦截"
                        data.code == 0 -> "已放行"
                        data.code == 3 -> "无域名"
                        data.code == -1 -> "超时"
                        else -> "错误 " + data.code
                    }
                    requireNotNull(badge).apply {
                        if (text != resultLabel) {
                            text = resultLabel
                            setTextColor(if (data.denied) alert else accent)
                            round(if (data.denied) palette.onAlert else tint, 10)
                        }
                    }
                }
                is Rule -> {
                    name.text = data.title()
                    name.setTextColor(if (data.enabled) ink else muted)
                    detail.text = (if (data.deny) "拦截" else "放行") + "  ·  " + data.pkg.ifEmpty { "所有应用" }
                    detail.setTextColor(if (data.deny) alert else accent)
                    current = data
                    requireNotNull(switch).apply {
                        contentDescription = data.host
                        isChecked = data.enabled
                    }
                }
            }
        }
    }

    private fun openSourceApp(uid: Int, pkg: String) {
        if (packageManager.getPackagesForUid(uid)?.singleOrNull() != pkg) {
            Toast.makeText(this, "无法确定来源应用", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", pkg, null))
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "系统无法打开该应用的信息页", Toast.LENGTH_SHORT).show()
        }
    }

    private fun editor(old: Rule? = null, seed: String = "", origin: Origin? = null) {
        val content = box().apply { pad(20, 12) }
        val field = input("例如 example.com", old?.host ?: seed)
        content.add(field, 50)
        fun check(title: String, checked: Boolean) = CheckBox(this).apply {
            text = title; isChecked = checked; setTextColor(ink); textSize = 15f
            content.add(this, 48)
        }
        val children = check("包含所有子域名", old?.suffix == true)
        val allow = check("放行此域名", old?.deny == false)
        val scope = input("应用包名，留空对所有应用生效", old?.pkg ?: "")
        content.add(label("应用范围", 14, ink, true), gap = 8)
        content.add(scope, 48, gap = 6)
        if (origin != null) {
            val pkg = origin.names.singleOrNull()
            if (pkg != null) content.add(button("仅限 " + origin.label) { scope.setText(pkg) }, 46, gap = 8)
            else content.add(label(origin.label + "，无法唯一确定来源应用", 13, muted), gap = 8)
        }
        content.add(label("应用专属规则优先，随后匹配最具体的域名。已缓存的结果可能暂时有效。", 13, muted), gap = 12)
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (old != null) "编辑规则" else "添加规则")
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("取消", null).setPositiveButton("保存", null)
        if (old != null) dlg.setNeutralButton("删除") { _, _ -> store.update(old, null); refreshPage() }
        val dialog = dlg.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val host = runCatching { normalize(field.text.toString()) }.getOrNull()
            if (host == null) { field.error = "请输入域名，不含协议、路径或星号"; return@setOnClickListener }
            val pkg = scope.text.toString().trim()
            if (pkg.isNotEmpty() && runCatching { packageManager.getApplicationInfo(pkg, 0) }.isFailure) {
                scope.error = "没有找到此应用"; return@setOnClickListener
            }
            store.update(old, Rule(host, children.isChecked, !allow.isChecked, pkg, old?.enabled ?: true))
            dialog.dismiss()
            refreshPage()
            Toast.makeText(this, "已保存 " + host, Toast.LENGTH_SHORT).show()
        }
    }

    private val keys by lazy { Keys(this) }
    private val aiPrefs by lazy { getSharedPreferences("analysis", MODE_PRIVATE) }
    private val busy get() = ManualAnalysis.running
    private var scheduledView: Report? = null
    private val shownReport get() = scheduledView ?: ManualAnalysis.report
    private val report get() = shownReport?.result
    private val reportTitle get() = shownReport?.title.orEmpty()
    private var allLogs = false
    private val failure get() = ManualAnalysis.failure
    private val manualSelection = mutableSetOf<String>()
    private val diffSelection = mutableSetOf<String>()
    private var selectedDiffTime: String? = null
    private val selection get() = if (scheduledView == null) manualSelection else diffSelection

    private fun settings() {
        val form = box().apply { pad(20, 10) }
        fun secret(title: String, id: String): EditText {
            form.add(label(title, 14, ink, true), gap = 10)
            val edit = input("API Key", runCatching { keys.read(id) }.getOrDefault(""))
            edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            edit.isSaveEnabled = false
            edit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            form.add(edit, 48, gap = 5)
            return edit
        }
        val go = secret("OpenCode Go", "go")
        val model = input("OpenCode Go 模型 ID", keys.model)
        form.add(label("Go 模型 ID", 13, muted), gap = 8)
        form.add(model, 48, gap = 4)
        val deep = secret("DeepSeek · deepseek-flash", "deep")
        form.add(label("密钥仅在本机加密保存，清空后保存即可删除。", 13, muted), gap = 8)
        val auto = CheckBox(this).apply {
            text = "后台增量分析 · 每 15 分钟"
            isChecked = aiPrefs.contains("since")
            setTextColor(ink)
        }
        val autoProvider = Spinner(this).apply {
            adapter = ArrayAdapter(this@Main, android.R.layout.simple_spinner_dropdown_item,
                listOf("OpenCode Go · 增量分析", "DeepSeek · 联网增量分析"))
            setSelection(if (aiPrefs.getBoolean("scheduledDeep", aiPrefs.getInt("provider", 0) == 1)) 1 else 0)
            visibility = if (auto.isChecked) View.VISIBLE else View.GONE
        }
        auto.setOnCheckedChangeListener { _, enabled -> autoProvider.visibility = if (enabled) View.VISIBLE else View.GONE }
        form.add(auto, gap = 12)
        form.add(autoProvider)
        form.add(label("开启后，每轮只向所选服务发送新出现的应用与域名组合的查询摘要及提示词，可能消耗额度。没有新增时不请求，执行时间由系统调度。", 13, muted), gap = 4)
        form.add(label("分析提示词", 15, ink, true), gap = 14)
        val prompt = input("输入你的分析要求", Analyst.prompt(aiPrefs.getString("prompt", null)))
        prompt.setSingleLine(false)
        prompt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        prompt.minLines = 4
        prompt.gravity = Gravity.TOP
        form.add(prompt, gap = 6)
        form.add(button("恢复默认提示词") { prompt.setText(Analyst.DEFAULT_PROMPT) }, 46, gap = 6)
        val dialog = AlertDialog.Builder(this).setTitle("AI 设置")
            .setView(ScrollView(this).apply { addView(form) }).setNegativeButton("取消", null)
            .setPositiveButton("保存", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val autoDeep = autoProvider.selectedItemPosition == 1
            val autoKey = if (autoDeep) deep else go
            if (auto.isChecked && autoKey.text.isBlank()) {
                autoKey.error = "请填写后台增量分析所用服务的 API Key"
                autoKey.requestFocus()
                return@setOnClickListener
            }
            runCatching {
                keys.save("go", go.text.toString())
                keys.save("deep", deep.text.toString())
                keys.model = model.text.toString()
                DiffSchedule.configure(this, auto.isChecked, autoDeep)
                aiPrefs.edit().putString("prompt", prompt.text.toString().trim().ifEmpty { null }).apply()
            }.onSuccess {
                dialog.dismiss()
                if (tab == 3 && report == null) showTab(3, options = true)
                Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(this, "未能保存密钥或安排后台任务", Toast.LENGTH_LONG).show() }
        }
    }

    private fun analyzePage() {
        val page = box().apply { pad(0, 5) }
        body.add(ScrollView(this).apply { addView(page) }, 0, -1, 1f)
        val card = box().apply { round(surface); pad(14, 12) }
        report?.let {
            page.add(button("返回分析结果 · 已选 ${selection.size} 项") { showTab(3) }, 48)
        }
        page.add(card, gap = if (report == null) 0 else 10)
        val service = Spinner(this)
        service.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("OpenCode Go · 分析", "DeepSeek · 联网分析"))
        service.setSelection(aiPrefs.getInt("provider", 0))
        card.add(service, 48)
        val scope = if (search.isBlank()) "" else "搜索「$search」"
        val info = label("正在读取日志…", 19, ink, true)
        card.add(info, gap = 8)
        card.add(label("已排除拦截记录和当前规则拦截的域名", 13, muted), gap = 4)
        val full = CheckBox(this).apply {
            text = "全量分析近 24 小时日志"
            setTextColor(ink)
            isChecked = allLogs
        }
        card.add(full, 46)
        var snapshot: LogInput? = null
        fun readLogs() {
            val token = ++revision
            snapshot = null
            info.text = "正在读取日志…"
            store.loadAnalysis(search, allLogs) { logs ->
                runOnUiThread {
                    if (isDestroyed || token != revision || tab != 3) return@runOnUiThread
                    snapshot = logs
                    info.text = if (logs.count == 0) "暂无可分析的日志"
                        else "${logs.count} 条查询 · ${logs.names.size} 个域名"
                }
            }
        }
        val range = logRange(scope, ::readLogs)
        range.visibility = if (allLogs) View.GONE else View.VISIBLE
        card.add(range)
        full.setOnCheckedChangeListener { _, on ->
            allLogs = on
            range.visibility = if (on) View.GONE else View.VISIBLE
            readLogs()
        }
        val controls = box(true)
        controls.add(button("查看摘要") {
            val logs = snapshot ?: return@button
            if (logs.count == 0) return@button
            val preview = logs.domains.joinToString("\n\n") { domain ->
                domain.domain + "\n" + domain.apps.joinToString("\n") { app ->
                    val details = (app.types.entries + app.outcomes.entries).joinToString(" · ") { "${it.key} × ${it.value}" }
                    "${app.label} · ${app.count} 次\n${app.first} — ${app.last}\n$details"
                }
            }
            AlertDialog.Builder(this).setTitle("待发送的日志摘要").setMessage(preview)
                .setPositiveButton("关闭", null).show()
        }, 44, 0, 1f)
        controls.add(button("刷新日志", surface) { if (!busy) readLogs() }, 44, 0, 1f)
        card.add(controls, gap = 12)
        card.add(label("点击分析会把域名、应用名称、次数、时间、查询类型、结果和提示词发送给所选服务，可能消耗额度。", 13, muted), gap = 12)
        readLogs()
        val runButton = button("开始分析日志", accent, palette.onAccent) {
            if (busy) return@button
            val logs = snapshot ?: return@button
            if (logs.count == 0) {
                Toast.makeText(this, "没有可分析的未拦截记录", Toast.LENGTH_SHORT).show()
                return@button
            }
            val deep = service.selectedItemPosition == 1
            val mode = if (deep) "deep" else "go"
            aiPrefs.edit().putInt("provider", service.selectedItemPosition).apply()
            val key = runCatching { keys.read(mode) }.getOrNull()
            if (key.isNullOrBlank()) { settings(); return@button }
            val model = keys.model
            val prompt = Analyst.prompt(aiPrefs.getString("prompt", null))
            manualSelection.clear()
            val history = store
            ManualAnalysis.launch(this) {
                val result = Analyst.run(deep, logs, key, model, prompt)
                history.markAnalyzed(logs, result)
                Report(if (deep) "DeepSeek" else "OpenCode Go · $model",
                    logs.domains.associate { it.domain to it.summary }, result)
            }
        }
        runButton.isEnabled = !busy
        if (busy) runButton.text = "正在后台分析…"
        card.add(runButton, 50, gap = 12)
        if (failure.isNotEmpty()) page.add(label(failure, 14, alert), gap = 12)
        val autoCard = box().apply { round(surface); pad(14, 12) }
        val active = aiPrefs.contains("since")
        autoCard.add(label(if (active) "后台增量分析 · 每 15 分钟" else "后台增量分析 · 已关闭", 16, ink, true))
        autoCard.add(label(aiPrefs.getString("lastCheck", null) ?: "按应用和域名去重，没有新增时不调用 AI。", 13, muted), gap = 6)
        val stamp = aiPrefs.getString("diffTime", null)
        if (stamp != null) autoCard.add(button("查看增量结果 · $stamp") {
            val saved = aiPrefs.getString("lastDiff", null) ?: return@button
            if (stamp != selectedDiffTime) diffSelection.clear()
            selectedDiffTime = stamp
            scheduledView = Report.decode(saved)
            showTab(3)
        }, 48, gap = 10)
        autoCard.add(button("设置后台增量分析", surface, accent) { settings() }, 44, gap = 4)
        page.add(autoCard, gap = 10)
    }

    private fun resultPage(analysis: Analysis) {
        val header = box(true)
        val summary = box()
        val heading = if (scheduledView == null) "分析结果" else "增量结果"
        summary.add(label("$heading · ${analysis.rows.size} 个域名", 17, ink, true))
        val provider = if (reportTitle != "DeepSeek") reportTitle else
            if (analysis.searched) "DeepSeek · 已检索 · ${analysis.sources.size} 条来源" else "DeepSeek · 未检测到联网搜索"
        if (provider.isNotEmpty()) summary.add(label(provider, 12, muted), gap = 2)
        header.add(summary, -2, 0, 1f)
        header.add(button("分析选项") { showTab(3, options = true) }, 44, 90)
        body.add(header, gap = 4)

        val count = label("", 15, ink, true)
        val block = button("拦截所选域名", accent, palette.onAccent) {
            val chosen = selection.toSet()
            AlertDialog.Builder(this).setTitle("为所有应用添加精确拦截规则？")
                .setMessage("将替换同域名的全局精确规则。\n\n" + chosen.joinToString("\n"))
                .setNegativeButton("取消", null).setPositiveButton("添加") { _, _ ->
                    store.blockDomains(chosen)
                    selection.clear()
                    showTab(2)
                }.show()
        }
        fun updateBar() {
            count.text = "已选 ${selection.size} 项"
            block.isEnabled = selection.isNotEmpty()
            block.alpha = if (block.isEnabled) 1f else 0.45f
        }
        val results = ListView(this).apply {
            divider = null
            dividerHeight = dp(8)
            pad(0, 8)
            clipToPadding = false
            analysis.sources.forEach { source ->
                val link = label("↗  " + source.title + "\n" + source.url, 13, accent)
                link.pad(8, 8)
                link.setOnClickListener {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(source.url))) }
                }
                addFooterView(link, null, false)
            }
            adapter = Findings(analysis.rows.sortedBy { it.action != "建议拦截" }, ::updateBar)
        }
        body.add(results, 0, -1, 1f, gap = 6)
        val bar = box(true).apply { round(surface); pad(12, 8) }
        bar.add(count, 48, 0, 1f)
        bar.add(block, 48, 0, 1.45f)
        body.add(bar, gap = 6)
        updateBar()
    }

    private inner class Findings(
        val rows: List<Finding>, val onSelection: () -> Unit
    ) : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView?.tag as? FindingRow ?: FindingRow()
            row.bind(rows[position], onSelection)
            return row.card
        }
    }

    private inner class FindingRow {
        val card = box().apply { round(surface); pad(12, 10) }
        private val check = CheckBox(this@Main).apply { setTextColor(ink); textSize = 16f }
        private val origin = label("", 13, muted)
        private val action = label("", 14, accent, true)
        private val reason = label("", 14, muted)

        init {
            card.tag = this
            card.add(check)
            card.setOnClickListener { check.toggle() }
            card.add(origin, gap = 3)
            card.add(action, gap = 4)
            card.add(reason, gap = 5)
        }

        fun bind(item: Finding, onSelection: () -> Unit) {
            check.setOnCheckedChangeListener(null)
            check.text = item.domain
            check.isChecked = item.domain in selection
            check.setOnCheckedChangeListener { _, on ->
                if (on) selection.add(item.domain) else selection.remove(item.domain)
                onSelection()
            }
            origin.text = shownReport?.summaries?.get(item.domain)
            origin.visibility = if (origin.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            action.text = item.action
            action.setTextColor(if (item.action == "建议拦截") alert else accent)
            reason.text = item.reason
        }
    }
}
