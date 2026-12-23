package com.marketmind.ai

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.ZonedDateTime

/**
 * Foreground service that watches the market while the app is closed. It posts notifications and, if turned on,
 * runs the virtual-money paper trader. It is read-only: it never places a real order.
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private lateinit var store: Store
    private val lastSetup = HashMap<String, Long>()
    private var scanJob: Job? = null
    @Volatile private var ready: BrainResult? = null // a finished scan waiting to be used once

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = Store(applicationContext)
        Notifier.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notifier.monitorNotification(this, "Starting...")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifier.MONITOR_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifier.MONITOR_ID, n)
        }
        if (job?.isActive != true) job = scope.launch { loop() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun marketOpen(now: ZonedDateTime): Boolean {
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
        val m = now.hour * 60 + now.minute
        return m >= 9 * 60 + 15 && m < 15 * 60 + 30
    }

    private suspend fun loop() {
        var n = 0
        while (true) {
            val st = store.loadSettings()
            if (!st.bgAlerts && !st.paperAuto) {
                stopSelf()
                return
            }
            val now = ZonedDateTime.now(IST)
            val clock = "%02d:%02d:%02d".format(now.hour, now.minute, now.second)
            eventHeadsUp(now)
            loginReminder(st, now)
            when {
                st.token.isBlank() -> Notifier.updateMonitor(this, "Add your Upstox or FYERS token in the app to start monitoring")
                !marketOpen(now) -> Notifier.updateMonitor(this, "Market closed. Monitoring resumes at 9:15 IST")
                else -> {
                    try {
                        cycle(st, now, n)
                        Notifier.updateMonitor(this, if (st.paperAuto) "Watching and paper trading. Last check $clock" else "Watching the market. Last check $clock")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("MarketMind", "monitor cycle failed", e)
                        Notifier.updateMonitor(this, "Connection problem at $clock: ${e.message?.take(60) ?: "unknown"}")
                        if (e.message?.contains("invalid or expired") == true) loginAlert(st, now)
                        offlineExits(st, now)
                    }
                }
            }
            n++
            delay(15_000)
        }
    }

    private fun once(key: String, title: String, text: String) {
        if (key !in store.notified() && Notifier.alert(this, title, text)) store.markNotified(key)
    }

    private fun loginAlert(st: Settings, now: ZonedDateTime) =
        once("login:${now.toLocalDate()}:${now.hour}", "${Market.providerName(st.token)} login needed", "Live prices have stopped, so alerts and paper trading are paused. Open the app and go to More > Settings.")

    /** FYERS tokens end at 6:30 every morning. Remind the user before the market opens. */
    private fun loginReminder(st: Settings, now: ZonedDateTime) {
        if (!Market.isFyers(st.token) || now.dayOfWeek.value >= 6) return
        val m = now.hour * 60 + now.minute
        if (m < 8 * 60 + 45 || m > 15 * 60) return
        val cut = now.toLocalDate().atTime(6, 30).atZone(IST).toInstant().toEpochMilli()
        if (store.tokenSavedAt() < cut) once("reminder:${now.toLocalDate()}", "Connect FYERS for today", "Yesterday's login has ended. Open MarketMind AI > More > Settings and tap Connect FYERS.")
    }

    /** Runs the exit rules without prices: warns that stops are not being checked, and still closes at the end of the day. */
    private fun offlineExits(st: Settings, now: ZonedDateTime) {
        for ((acct, cap) in accounts(st)) store.updatePaper(cap, acct) { b ->
            val r = PaperEngine.step(b, st, emptyMap(), null, now)
            r.events.forEach { Notifier.alert(this, "Paper trade", it) }
            r.book
        }
    }

    private fun accounts(st: Settings): List<Pair<String, Double>> = listOf(MAIN to st.capital, FNO to st.fnoCapital)

    /** One heads-up per event per day (after 8:30 IST on weekdays) for big scheduled events today or tomorrow. */
    private fun eventHeadsUp(now: ZonedDateTime) {
        if (now.dayOfWeek.value >= 6 || now.hour * 60 + now.minute < 8 * 60 + 30) return
        val today = now.toLocalDate()
        val done = store.notified()
        for (e in Events.between(today, today.plusDays(1))) {
            if (e.level < 3 && !(e.level == 2 && e.date == today)) continue
            val k = "event:${e.date}:${e.title}"
            if (k in done) continue
            val whenText = if (e.date == today) "today" else "tomorrow"
            if (Notifier.alert(this, "Heads up: ${e.title}", "Scheduled $whenText. ${e.detail}")) store.markNotified(k)
        }
    }

    private suspend fun cycle(st: Settings, now: ZonedDateTime, n: Int) {
        val instruments = INDICES + store.loadWatchlist()
        val positions = store.loadPositions()
        val alerts = store.loadAlerts().filter { !it.triggered }
        val paperPos = accounts(st).flatMap { (a, c) -> store.loadPaper(c, a).positions }
        val keys = (instruments.map { it.key } + positions.map { it.key } + alerts.map { it.key } + paperPos.map { it.key }).distinct()
        val quotes = Market.ltp(keys, st.token, 10_000)
        checkPriceAlerts(alerts, quotes)
        checkPositions(positions, quotes)

        val m = now.hour * 60 + now.minute
        val alertWindow = st.setupAlerts && m >= 9 * 60 + 30 && m < 15 * 60
        val paperWindow = st.paperAuto && m >= 9 * 60 + 30 && m < 15 * 60 + 15
        // The scan runs on its own, so a slow one never delays the stop-loss checks above and below.
        if (n % 4 == 0 && (alertWindow || paperWindow) && scanJob?.isActive != true) {
            scanJob = scope.launch {
                try {
                    ready = Brain.scan(st, instruments.filter { !it.isIndex }, now, 30_000)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("MarketMind", "scan failed", e)
                }
            }
        }
        val brain = ready?.takeIf { System.currentTimeMillis() - it.at < 60_000 }
        ready = null
        if (brain != null && alertWindow) alertSetups(st, brain.items)

        // Exits also run while paper trading is switched off, so no open position is forgotten.
        val live = if (brain == null) quotes else brain.quotes + quotes
        val rejects = ArrayList<Reject>()
        for ((acct, cap) in accounts(st)) {
            val before = store.loadPaper(cap, acct)
            if (!st.paperAuto && before.positions.isEmpty()) continue
            val other = accounts(st).filter { it.first != acct }.flatMap { (a, c) -> store.loadPaper(c, a).positions }
            var events: List<String> = emptyList()
            store.updatePaper(cap, acct) { b ->
                val enabled = st.paperAuto && (acct == MAIN || st.fnoAccount)
                val d = if (brain == null || !paperWindow || !enabled) null
                else TradeSelector.decide(acct, b, other, st, brain.items, live, brain.chains, brain.futs, brain.regime.name, now)
                d?.let { rejects += it.rejects }
                val r = PaperEngine.step(b, st, live, brain?.items, now, d?.pick, if (acct == FNO) 1 else 0)
                events = r.events
                r.book
            }
            events.forEach { Notifier.alert(this, if (acct == FNO) "Paper trade (F&O account)" else "Paper trade", it) }
        }
        if (st.paperAuto) {
            val old = store.loadRejects()
            val new = RejectBook.follow(RejectBook.add(old, rejects), quotes, now)
            if (new != old) store.saveRejects(new)
        }

        if (st.setupAlerts && n % 240 == 0) smaAlerts(st, instruments)
    }

    private fun checkPriceAlerts(alerts: List<PriceAlert>, quotes: Map<String, Quote>) {
        val done = store.notified()
        for (a in alerts) {
            val k = "alert:${a.id}"
            if (k in done) continue
            val ltp = quotes[a.key]?.ltp ?: continue
            val hit = if (a.above) ltp >= a.price else ltp <= a.price
            if (hit && Notifier.alert(
                    this, "Price alert: ${a.symbol}",
                    "${a.symbol} is ${if (a.above) "above" else "below"} %.2f (now %.2f)".format(a.price, ltp),
                )
            ) store.markNotified(k)
        }
    }

    private fun checkPositions(positions: List<Position>, quotes: Map<String, Quote>) {
        val done = store.notified()
        for (p in positions) {
            val ltp = quotes[p.key]?.ltp ?: continue
            val r = p.rNow(ltp)
            val hitStop = if (p.long) ltp <= p.stop else ltp >= p.stop
            val hitTarget = if (p.long) ltp >= p.target else ltp <= p.target
            fun once(stage: String, title: String, text: String) {
                val k = "pos:${p.id}:$stage"
                if (k !in done && Notifier.alert(this, title, text)) store.markNotified(k)
            }
            when {
                hitStop -> once("stop", "STOP HIT: ${p.symbol}", "Price %.2f reached your stop %.2f. Exit as planned.".format(ltp, p.stop))
                hitTarget -> once("target", "TARGET HIT: ${p.symbol}", "Price %.2f reached your target %.2f. Book profit or trail the stop.".format(ltp, p.target))
                r >= 1.0 -> once("1r", "${p.symbol} is +1R", "Consider booking half and moving the stop to breakeven (%.2f).".format(p.entry))
            }
        }
    }

    /** Hourly check for a fresh daily SMA crossover. Each crossover is announced once. */
    private suspend fun smaAlerts(st: Settings, instruments: List<Instrument>) {
        val today = java.time.LocalDate.now(IST)
        val res = Screener.screen(instruments.filter { !it.isIndex }, st.smaFast, st.smaSlow, 1, false) { inst ->
            try {
                Market.daily(inst.key, st.token, today.minusDays(420), today)
            } catch (e: Exception) {
                null
            }
        }
        val done = store.notified()
        for (r in res) {
            if (!r.fresh) continue
            val k = "sma:${r.inst.key}:${r.crossDate}:${r.bullish}"
            if (k in done) continue
            val dir = if (r.bullish) "above" else "below"
            val sent = Notifier.alert(
                this,
                "${r.signal}: ${r.inst.symbol}",
                "${st.smaFast}-day SMA crossed $dir the ${st.smaSlow}-day SMA. Close %.2f".format(r.close),
                "The ${st.smaFast}-day SMA crossed $dir the ${st.smaSlow}-day SMA (${r.crossDate}). Close %.2f.\nCrossovers lag and often fail in sideways markets. Check the chart in the app, then decide and place any order yourself. Not investment advice.".format(r.close),
            )
            if (sent) store.markNotified(k)
        }
    }

    private fun alertSetups(st: Settings, scan: List<ScanItem>) {
        val disc = Analysis.discipline(store.loadJournal(), st)
        if (disc.blocked) return
        for (item in scan) {
            val tech = item.tech
            val setup = item.setup ?: continue
            if (tech.signal == "WAIT" || setup.blocks.isNotEmpty() || setup.total < st.minScore) continue
            val key = "${item.inst.key}:${item.long}"
            val nowMs = System.currentTimeMillis()
            if (nowMs - (lastSetup[key] ?: 0L) < 45 * 60_000L) continue
            val side = if (item.long) "LONG" else "SHORT"
            val sizeText = if (item.inst.isIndex) "Trade it via options: size it in the Options tab." else "Qty ${item.qty}, max loss ${money(item.risk)}."
            val sent = Notifier.alert(
                this,
                "$side setup: ${item.inst.symbol} (score ${setup.total})",
                "Entry ~%.2f  Stop %.2f  Target %.2f".format(item.plan.entry, item.plan.stop, item.plan.t2),
                "Entry ~%.2f, stop %.2f, target 1 %.2f, target 2 %.2f.\n%s\nWhy: %s\nOpen the app to review the chart and checklist. Place any order yourself in your broker app. Not investment advice."
                    .format(item.plan.entry, item.plan.stop, item.plan.t1, item.plan.t2, sizeText, setup.groups.sortedByDescending { it.points }.take(3).joinToString("; ") { it.why }),
            )
            if (sent) lastSetup[key] = nowMs
        }
    }

    companion object {
        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, MonitorService::class.java))
            } catch (e: Exception) {
                // Android may refuse a background start; the user can reopen the app to restart it.
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MonitorService::class.java))
        }
    }
}

/** Restarts monitoring after the phone reboots, if the user had it turned on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val s = Store(context).loadSettings()
        if (s.bgAlerts || s.paperAuto) MonitorService.start(context)
    }
}
