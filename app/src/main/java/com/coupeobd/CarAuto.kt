package com.coupeobd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Lance une connexion depuis l'écran de la voiture (même session que l'appli du téléphone). */
object Connector {
    @SuppressLint("MissingPermission")
    fun startLast(ctx: Context): Boolean {
        val mac = Prefs.lastMac(ctx) ?: return false
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return false
        val dev = try { adapter.getRemoteDevice(mac) } catch (e: Exception) { return false }
        AppState.session?.shutdown()
        AppState.session = ObdSession(ctx.applicationContext, dev, false, Prefs.batching(ctx)).also { it.start() }
        return true
    }

    fun startDemo(ctx: Context) {
        AppState.session?.shutdown()
        AppState.session = ObdSession(ctx.applicationContext, null, true, Prefs.batching(ctx)).also { it.start() }
    }
}

/**
 * Service Android Auto : l'appli du téléphone fait la lecture OBD, l'écran de la voiture affiche
 * les mêmes valeurs en liste (Android Auto n'autorise pas les courbes ni la recopie d'écran).
 */
class VroumCarService : CarAppService() {
    // Validateur permissif : adapté à une installation hors Play Store (mode développeur d'Android Auto).
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = LiveCarScreen(carContext)
    }
}

class LiveCarScreen(ctx: CarContext) : Screen(ctx) {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            handler.postDelayed(this, 1000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                handler.removeCallbacks(tick)
                handler.postDelayed(tick, 1000)
            }

            override fun onStop(owner: LifecycleOwner) { handler.removeCallbacks(tick) }
            override fun onDestroy(owner: LifecycleOwner) { handler.removeCallbacks(tick) }
        })
    }

    private fun message(text: String, vararg actions: Action): Template {
        val b = MessageTemplate.Builder(text).setTitle("VroumVroumScan").setHeaderAction(Action.APP_ICON)
        for (a in actions) b.addAction(a)
        return b.build()
    }

    override fun onGetTemplate(): Template {
        val s = AppState.session
        if (s == null || s.link == Link.IDLE || s.link == Link.ERROR) {
            val text = if (s != null && s.link == Link.ERROR) "${s.status}. ${s.detail}"
            else "Pas de connexion à la voiture."
            val connect = Action.Builder().setTitle("Connecter").setOnClickListener {
                Connector.startLast(carContext)
                invalidate()
            }.build()
            val demo = Action.Builder().setTitle("Démo").setOnClickListener {
                Connector.startDemo(carContext)
                invalidate()
            }.build()
            return message(text, connect, demo)
        }
        if (s.link != Link.CONNECTED) return message(s.status)

        val limit = try {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        } catch (e: Exception) {
            6
        }
        val saved = Prefs.order(carContext, 3)
        val names = Prefs.custom(carContext).sortedBy { val i = saved.indexOf(it); if (i < 0) Int.MAX_VALUE else i }
        val defs = s.allDefs()
        val list = ItemList.Builder()
        var n = 0
        for (name in names) {
            if (n >= limit) break
            val d = defs.firstOrNull { it.name == name } ?: continue
            val v = s.values[name]
            val text = when {
                v.isNullOrEmpty() -> "--"
                d.num == null -> v
                else -> niceValue(v) + " " + d.unit
            }
            list.addItem(Row.Builder().setTitle(text).addText(d.label).build())
            n++
        }
        if (n == 0) return message("Aucune valeur à afficher. Choisis-les dans l'onglet Perso de l'appli.")

        val rec = Action.Builder()
            .setTitle(if (s.recording) "■ STOP" else "● REC")
            .setOnClickListener {
                if (s.recording) s.stopRecording() else s.startRecording()
                invalidate()
            }.build()
        return ListTemplate.Builder()
            .setTitle("VroumVroumScan")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list.build())
            .setActionStrip(ActionStrip.Builder().addAction(rec).build())
            .build()
    }
}
