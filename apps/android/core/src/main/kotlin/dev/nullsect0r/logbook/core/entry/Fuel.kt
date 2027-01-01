package dev.nullsect0r.logbook.core.entry

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Fuel's quantity, price per unit and cost: any two fill the third (PLAN §8), with the web app's
 * maths and rounding (src/lib/entries.ts `writeEntry`, src/components/QuickEntry.tsx):
 *  - cost  = qty × price, `toFixed(2)`
 *  - price = cost ÷ qty,  `toFixed(4)`
 *  - qty   = cost ÷ price, `toFixed(3)`
 * The arithmetic is on doubles, as in JavaScript, and `toFixed` rounds the double's exact value
 * half-up, which is what [BigDecimal] of the double with [RoundingMode.HALF_UP] does.
 */
object Fuel {
    /** The web's `numeric()`: blank is null; `$`, commas and spaces are ignored; not a number is null. */
    fun numeric(raw: String?): Double? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        return s.replace(Regex("""[$,\s]"""), "").toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** JavaScript's `Number.prototype.toFixed` for the values a form holds. */
    fun toFixed(v: Double, digits: Int): String = BigDecimal(v).setScale(digits, RoundingMode.HALF_UP).toPlainString()

    /** JavaScript's `String(n)` for a parsed amount: "12.40" is "12.4", "3" is "3". */
    fun plain(v: Double): String = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }

    fun cost(qty: Double, price: Double): String = toFixed(qty * price, 2)
    fun price(cost: Double, qty: Double): String = toFixed(cost / qty, 4)
    fun qty(cost: Double, price: Double): String = toFixed(cost / price, 3)

    data class Amounts(val qty: String?, val price: String?, val cost: String?)

    /**
     * What the server stores for these inputs: the two given, normalised, and the third worked out.
     * A zero counts as missing, as the web's truthiness check does. All three given: kept as typed.
     */
    fun complete(qty: String?, price: String?, cost: String?): Amounts {
        val q = numeric(qty)?.takeIf { it != 0.0 }
        val p = numeric(price)?.takeIf { it != 0.0 }
        val c = numeric(cost)?.takeIf { it != 0.0 }
        return when {
            q != null && p != null && c == null -> Amounts(plain(q), plain(p), cost(q, p))
            q != null && c != null && p == null -> Amounts(plain(q), price(c, q), plain(c))
            p != null && c != null && q == null -> Amounts(qty(c, p), plain(p), plain(c))
            else -> Amounts(numeric(qty)?.let(::plain), numeric(price)?.let(::plain), numeric(cost)?.let(::plain))
        }
    }

    enum class Field { QTY, PRICE, COST }

    /**
     * The form as you type: the field you didn't fill follows the other two until you type in it
     * (the web's "cost follows price × quantity until you type a different total"). [filled] is
     * the field the form worked out, or null when all three are yours.
     */
    data class Form(val qty: String = "", val price: String = "", val cost: String = "", val filled: Field? = null) {
        fun edit(field: Field, value: String): Form {
            val typed = when (field) {
                Field.QTY -> copy(qty = value)
                Field.PRICE -> copy(price = value)
                Field.COST -> copy(cost = value)
            }.let { if (it.filled == field) it.copy(filled = null) else it }
            // Clear what we filled before, then fill again from what is typed.
            val base = when (typed.filled) {
                Field.QTY -> typed.copy(qty = "", filled = null)
                Field.PRICE -> typed.copy(price = "", filled = null)
                Field.COST -> typed.copy(cost = "", filled = null)
                null -> typed
            }
            return base.fill()
        }

        private fun fill(): Form {
            val q = numeric(qty)?.takeIf { it != 0.0 }
            val p = numeric(price)?.takeIf { it != 0.0 }
            val c = numeric(cost)?.takeIf { it != 0.0 }
            return when {
                q != null && p != null && cost.isBlank() -> copy(cost = cost(q, p), filled = Field.COST)
                q != null && c != null && price.isBlank() -> copy(price = price(c, q), filled = Field.PRICE)
                p != null && c != null && qty.isBlank() -> copy(qty = qty(c, p), filled = Field.QTY)
                else -> this
            }
        }

        /** What to save: the server's rule applied to what is in the boxes. */
        fun amounts(): Amounts = when (filled) {
            Field.QTY -> complete(null, price, cost)
            Field.PRICE -> complete(qty, null, cost)
            Field.COST -> complete(qty, price, null)
            null -> complete(qty, price, cost)
        }

        /** Price × quantity differs from a typed cost (the web's "Price × quantity is $x" hint). */
        fun costDiffers(): String? {
            if (filled != null) return null
            val q = numeric(qty) ?: return null
            val p = numeric(price) ?: return null
            val c = numeric(cost) ?: return null
            val computed = cost(q, p)
            return computed.takeIf { it != toFixed(c, 2) }
        }

        companion object {
            /** An existing entry: a cost that matches price × qty keeps following (as on the web). */
            fun of(qty: String?, price: String?, cost: String?): Form {
                val q = numeric(qty); val p = numeric(price); val c = numeric(cost)
                val follows = q != null && p != null && c != null && cost(q, p) == toFixed(c, 2)
                return Form(qty.orEmpty(), price.orEmpty(), cost.orEmpty(), if (follows) Field.COST else null)
            }
        }
    }
}
