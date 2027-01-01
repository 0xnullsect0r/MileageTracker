@file:Suppress("DEPRECATION") // setTitle/setHeaderAction: Header needs car API 7, the GTI's host may be older.

package dev.nullsect0r.logbook.car

import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.nullsect0r.logbook.R
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.trip.TripService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Limits the host sets (PLAN §7 small screen): never assume width, ask ConstraintManager. */
object CarLimits {
    const val TITLE_MAX = 20
    const val GRID_FALLBACK = 6
    const val LIST_FALLBACK = 6
    const val PANE_FALLBACK = 4

    fun limit(car: CarContext, type: Int, fallback: Int): Int =
        runCatching { car.getCarService(ConstraintManager::class.java).getContentLimit(type) }.getOrDefault(fallback).coerceAtLeast(1)

    fun grid(car: CarContext) = limit(car, ConstraintManager.CONTENT_LIMIT_TYPE_GRID, GRID_FALLBACK)
    fun list(car: CarContext) = limit(car, ConstraintManager.CONTENT_LIMIT_TYPE_LIST, LIST_FALLBACK)
    fun pane(car: CarContext) = limit(car, ConstraintManager.CONTENT_LIMIT_TYPE_PANE, PANE_FALLBACK)

    fun title(s: String) = if (s.length <= TITLE_MAX) s else s.take(TITLE_MAX - 1) + "…"

    fun icon(car: CarContext, @DrawableRes id: Int) = CarIcon.Builder(IconCompat.createWithResource(car, id)).build()
}

/**
 * A car screen whose data comes from Room. [load] fills the state (tests call it directly), the
 * template reads only that state, and [refreshMs] keeps it fresh while the screen is visible.
 */
abstract class CarScreen(car: CarContext, protected val model: CarModel) : Screen(car) {
    protected open val refreshMs: Long? = null
    private var ticker: Job? = null

    abstract suspend fun load()

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ticker = model.scope.launch(Dispatchers.Main) {
                    do { load(); invalidate(); refreshMs?.let { delay(it) } } while (isActive && refreshMs != null)
                }
            }
            override fun onStop(owner: LifecycleOwner) { ticker?.cancel() }
        })
    }

    /** Writes outlive the screen (popping it must not cancel a save). */
    protected fun act(block: suspend () -> Unit) { model.scope.launch(Dispatchers.Main) { block() } }

    protected fun toast(text: String) = CarToast.makeText(carContext, text, CarToast.LENGTH_SHORT).show()

    protected fun message(title: String, text: String, vararg actions: Action): Template {
        val b = MessageTemplate.Builder(text).setTitle(CarLimits.title(title)).setHeaderAction(Action.BACK)
        actions.take(2).forEach { b.addAction(it) }
        return b.build()
    }

    protected fun action(title: String, onClick: () -> Unit) = Action.Builder().setTitle(title).setOnClickListener(onClick).build()

    /** Sign-in templates only take parked-only actions. */
    protected fun parkedAction(title: String, onClick: () -> Unit) =
        Action.Builder().setTitle(title).setOnClickListener(androidx.car.app.model.ParkedOnlyOnClickListener.create(onClick)).build()
}

/** Home (PLAN §7): the trip status as the title, six one-word tiles, Start/Stop trip in the action strip. */
class HomeScreen(car: CarContext, model: CarModel) : CarScreen(car, model) {
    override val refreshMs = 10_000L
    var snapshot: CarSnapshot? = null; private set

    override suspend fun load() { snapshot = model.snapshot() }

    override fun onGetTemplate(): Template {
        val s = snapshot ?: return GridTemplate.Builder().setTitle("Logbook").setHeaderAction(Action.APP_ICON).setLoading(true).build()
        val items = listOf(
            tile("Fuel", R.drawable.ic_car_fuel, null) { screenManager.push(FuelScreen(carContext, model)) },
            tile("Expense", R.drawable.ic_car_expense, null) { screenManager.push(PresetScreen(carContext, model, PresetKind.EXPENSE)) },
            tile("Note", R.drawable.ic_car_note, null) { screenManager.push(PresetScreen(carContext, model, PresetKind.NOTE)) },
            tile("Purpose", R.drawable.ic_car_purpose, when (s.business) { true -> "Business"; false -> "Personal"; null -> null }) { togglePurpose() },
            tile("Odometer", R.drawable.ic_car_odometer, s.odometerTicks?.let { Units.formatReading(it, s.units) }) {
                screenManager.push(odometerScreen(carContext, model, s))
            },
            tile("Car", R.drawable.ic_car_car, s.vehicle?.name) { screenManager.push(VehicleScreen(carContext, model)) },
        )
        val list = ItemList.Builder()
        items.take(CarLimits.grid(carContext)).forEach { list.addItem(it) }
        val trip = if (s.trip == null) {
            Action.Builder().setTitle("Start trip").setIcon(CarLimits.icon(carContext, R.drawable.ic_car_start)).setOnClickListener { startTrip() }.build()
        } else {
            Action.Builder().setTitle("Stop trip").setIcon(CarLimits.icon(carContext, R.drawable.ic_car_stop)).setOnClickListener { stopTrip() }.build()
        }
        return GridTemplate.Builder()
            .setTitle(s.status())
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list.build())
            .setActionStrip(ActionStrip.Builder().addAction(trip).build())
            .build()
    }

    private fun tile(title: String, @DrawableRes icon: Int, text: String?, onClick: () -> Unit): GridItem {
        val b = GridItem.Builder().setTitle(title).setImage(CarLimits.icon(carContext, icon), GridItem.IMAGE_TYPE_ICON).setOnClickListener(onClick)
        text?.let { b.setText(CarLimits.title(it)) }
        return b.build()
    }

    private fun togglePurpose() = act {
        when (val p = model.togglePurpose()) {
            null -> toast("No trip recording")
            else -> toast(if (p) "Business trip" else "Personal trip")
        }
        load(); invalidate()
    }

    private fun startTrip() = act {
        val vid = model.vehicleId() ?: return@act toast("Add a car on the phone first")
        val name = model.db.refs().vehicle(vid)?.name
        if (!TripService.connected(carContext, vid, name)) toast("Open Logbook on the phone to start")
        delay(500); load(); invalidate()
    }

    private fun stopTrip() = act {
        TripService.stopTrip(carContext)
        delay(1500); load(); invalidate()
    }
}

/**
 * Fuel (PLAN §7). Driving: one tap saves a "Fuel stop" draft. Parked: Gallons → Price/gal →
 * Odometer on the numeric keyboard, one field per screen; cost = price × qty.
 */
class FuelScreen(car: CarContext, model: CarModel) : CarScreen(car, model) {
    private var snapshot: CarSnapshot? = null
    override suspend fun load() { snapshot = model.snapshot() }

    override fun onGetTemplate(): Template {
        val stop = action("Fuel stop") { saveStop() }
        if (!model.parked) return message("Fuel", "Save a fuel stop now. Add gallons and price when parked or on the phone.", stop)
        return message("Fuel", "Fill up here, or save a stop and finish on the phone.", action("Fill up") { fillUp() }, stop)
    }

    private fun saveStop() = act {
        if (model.saveFuelStop() == null) toast("Add a car on the phone first") else toast("Fuel stop saved")
        screenManager.pop()
    }

    private fun fillUp() {
        val units = snapshot?.units
        val metric = units?.distanceUnit == dev.nullsect0r.logbook.core.units.DistanceUnit.KM
        screenManager.push(NumberScreen(carContext, model, if (metric) "Litres" else "Gallons", "e.g. 11.2", null, keep = false, parse = ::positive) { qty ->
            screenManager.push(NumberScreen(carContext, model, if (metric) "Price/L" else "Price/gal", "e.g. 3.49", null, keep = false, parse = ::positive) { price ->
                val s = snapshot
                val prefill = s?.odometerTicks?.let { Units.formatReading(it, s.units, grouped = false) }
                screenManager.push(NumberScreen(carContext, model, "Odometer", "Odometer", prefill, keep = prefill != null, parse = { it.toBigDecimalOrNull() }) { odo ->
                    act {
                        val ticks = odo?.let { runCatching { Units.parseReading(it.toPlainString(), s?.units ?: dev.nullsect0r.logbook.core.units.VehicleUnits()) }.getOrNull() }
                        val e = model.saveFuel(qty!!, price!!, ticks)
                        toast(if (e == null) "Add a car on the phone first" else "Fuel saved · $${e.cost}")
                        screenManager.popToRoot()
                    }
                })
            })
        })
    }
}

fun positive(s: String) = s.trim().toBigDecimalOrNull()?.takeIf { it.signum() > 0 }

/**
 * One numeric field on the car's keyboard (SignInTemplate + InputSignInMethod), parked only.
 * [keep] adds a "Keep" action that accepts the prefilled value; [onDone] gets null for Keep/Skip.
 */
class NumberScreen(
    car: CarContext, model: CarModel,
    val title: String, private val hint: String, private val prefill: String?,
    private val keep: Boolean, private val skip: Boolean = false,
    private val parse: (String) -> java.math.BigDecimal?,
    private val onDone: (java.math.BigDecimal?) -> Unit,
) : CarScreen(car, model) {
    private var error: String? = null
    override suspend fun load() = Unit

    override fun onGetTemplate(): Template {
        if (!model.parked) return message(title, "Park to enter the ${title.lowercase()}.")
        val input = androidx.car.app.model.signin.InputSignInMethod.Builder(object : androidx.car.app.model.InputCallback {
            override fun onInputSubmitted(text: String) {
                val v = parse(text)
                if (v == null) { error = "Enter a number"; invalidate() } else onDone(v)
            }
        })
            .setHint(hint)
            .setInputType(androidx.car.app.model.signin.InputSignInMethod.INPUT_TYPE_DEFAULT)
            .setKeyboardType(androidx.car.app.model.signin.InputSignInMethod.KEYBOARD_NUMBER)
            .setShowKeyboardByDefault(true)
        prefill?.let { input.setDefaultValue(it) }
        error?.let { input.setErrorMessage(it) }
        val b = androidx.car.app.model.signin.SignInTemplate.Builder(input.build())
            .setTitle(CarLimits.title(title))
            .setHeaderAction(Action.BACK)
        if (keep) b.addAction(parkedAction("Keep") { onDone(null) })
        if (skip) b.addAction(parkedAction("Skip") { onDone(null) })
        return b.build()
    }
}

/** Expense and Note presets (PLAN §7): pick one and it's saved; an Expense can take an amount when parked. */
class PresetScreen(car: CarContext, model: CarModel, val kind: PresetKind) : CarScreen(car, model) {
    var presets: List<Preset> = emptyList(); private set
    override suspend fun load() { presets = model.store.presets(kind) }

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        presets.take(CarLimits.list(carContext)).forEach { p ->
            val row = Row.Builder().setTitle(CarLimits.title(p.label)).setOnClickListener { pick(p) }
            p.amount?.let { row.addText("$$it") }
            list.addItem(row.build())
        }
        if (presets.isEmpty()) list.setNoItemsMessage("Add presets on the phone")
        return ListTemplate.Builder().setTitle(kind.title).setHeaderAction(Action.BACK).setSingleList(list.build()).build()
    }

    private fun pick(p: Preset) = act {
        val e = model.savePreset(kind, p) ?: return@act toast("Add a car on the phone first")
        toast("${p.label} saved")
        if (kind == PresetKind.EXPENSE && p.amount == null && model.parked) {
            screenManager.push(NumberScreen(carContext, model, "Amount", "e.g. 4.50", null, keep = false, skip = true, parse = ::positive) { amount ->
                act {
                    if (amount != null) { model.setAmount(e.clientId, amount); toast("$${CarModel.money(amount)} added") }
                    screenManager.popToRoot()
                }
            })
        } else screenManager.pop()
    }
}

/** Odometer (PLAN §7): parked-only entry, then the manual calibration of PLAN §2. */
fun odometerScreen(car: CarContext, model: CarModel, s: CarSnapshot): NumberScreen {
    lateinit var screen: NumberScreen
    screen = NumberScreen(car, model, "Odometer", "Odometer", s.odometerTicks?.let { Units.formatReading(it, s.units, grouped = false) }, keep = false,
        parse = { it.trim().toBigDecimalOrNull()?.takeIf { v -> v.signum() >= 0 } }) { v ->
        model.scope.launch(Dispatchers.Main) {
            val ticks = runCatching { Units.parseReading(v!!.toPlainString(), s.units) }.getOrNull()
            if (ticks == null) { CarToast.makeText(car, "Enter the odometer", CarToast.LENGTH_SHORT).show(); return@launch }
            model.saveOdometer(ticks)
            CarToast.makeText(car, "Odometer saved", CarToast.LENGTH_SHORT).show()
            screen.screenManager.popToRoot()
        }
    }
    return screen
}

/** Car: switch the vehicle the bound car (and the recording trip) belongs to. */
class VehicleScreen(car: CarContext, model: CarModel) : CarScreen(car, model) {
    var vehicles: List<dev.nullsect0r.logbook.data.Vehicle> = emptyList(); private set
    private var current: String? = null

    override suspend fun load() { vehicles = model.vehicles(); current = model.vehicleId() }

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        vehicles.take(CarLimits.list(carContext)).forEach { v ->
            val row = Row.Builder().setTitle(CarLimits.title(v.name)).setOnClickListener { pick(v.id, v.name) }
            if (v.id == current) row.addText("In use")
            list.addItem(row.build())
        }
        if (vehicles.isEmpty()) list.setNoItemsMessage("Sign in on the phone")
        return ListTemplate.Builder().setTitle("Car").setHeaderAction(Action.BACK).setSingleList(list.build()).build()
    }

    private fun pick(id: String, name: String) = act {
        model.switchVehicle(id)
        toast("$name in use")
        screenManager.pop()
    }
}
