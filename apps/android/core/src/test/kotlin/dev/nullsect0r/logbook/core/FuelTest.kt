package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.entry.Fuel
import dev.nullsect0r.logbook.core.entry.Fuel.Amounts
import dev.nullsect0r.logbook.core.entry.Fuel.Field
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Any two of qty/price/cost fill the third, matching src/lib/entries.ts and QuickEntry.tsx. */
class FuelTest {
    @Test fun costFromQtyAndPrice() {
        // (12.4 * 3.279).toFixed(2) in JavaScript is "40.66"
        assertEquals(Amounts("12.4", "3.279", "40.66"), Fuel.complete("12.4", "3.279", ""))
        // 1.005 * 1 = 1.00499999999999989... so toFixed(2) gives "1.00", not "1.01"
        assertEquals("1.00", Fuel.cost(1.005, 1.0))
        // 10.5 * 3.299 = 34.6395 as a double is 34.639499999999998; JavaScript gives "34.64"
        assertEquals("34.64", Fuel.cost(10.5, 3.299))
    }

    @Test fun priceFromQtyAndCost() {
        // (40 / 12.345).toFixed(4) = "3.2402"
        assertEquals(Amounts("12.345", "3.2402", "40"), Fuel.complete("12.345", null, "40.00"))
    }

    @Test fun qtyFromPriceAndCost() {
        // (45.67 / 3.459).toFixed(3) = "13.203"
        assertEquals(Amounts("13.203", "3.459", "45.67"), Fuel.complete("", "3.459", "$45.67"))
    }

    @Test fun allThreeKeptAndZeroIsMissing() {
        assertEquals(Amounts("10", "3", "31"), Fuel.complete("10", "3", "31"))
        assertEquals(Amounts("10", "3", "30.00"), Fuel.complete("10", "3", "0"))
        assertEquals(Amounts(null, "3", null), Fuel.complete("", "3", "abc"))
    }

    @Test fun numericLikeTheWeb() {
        assertEquals(1234.5, Fuel.numeric(" $1,234.50 "))
        assertNull(Fuel.numeric("  "))
        assertNull(Fuel.numeric("12a"))
        assertEquals("12.4", Fuel.plain(12.40))
    }

    @Test fun formFollowsUntilTyped() {
        var f = Fuel.Form().edit(Field.PRICE, "3.279").edit(Field.QTY, "12.4")
        assertEquals("40.66", f.cost); assertEquals(Field.COST, f.filled)
        f = f.edit(Field.QTY, "10")
        assertEquals("32.79", f.cost)
        // Typing the receipt total: the cost is yours now and stops following.
        f = f.edit(Field.COST, "33.00")
        assertNull(f.filled)
        assertEquals("32.79", f.costDiffers())
        f = f.edit(Field.QTY, "11")
        assertEquals("33.00", f.cost)
    }

    @Test fun formFillsPriceOrQty() {
        var f = Fuel.Form().edit(Field.QTY, "12.345").edit(Field.COST, "40")
        assertEquals("3.2402", f.price); assertEquals(Field.PRICE, f.filled)
        // Clearing an input clears what was worked out from it.
        f = f.edit(Field.QTY, "")
        assertEquals("", f.price); assertNull(f.filled)
        f = Fuel.Form().edit(Field.PRICE, "3.459").edit(Field.COST, "45.67")
        assertEquals("13.203", f.qty)
        assertEquals(Amounts("13.203", "3.459", "45.67"), f.amounts())
    }

    @Test fun existingEntryFollowsOnlyWhenItMatches() {
        assertEquals(Field.COST, Fuel.Form.of("12.4", "3.279", "40.66").filled)
        assertNull(Fuel.Form.of("12.4", "3.279", "41.00").filled)
    }

    @Test fun matchesCarRounding() {
        // The car's fill-up (CarModel.cost) and the form agree.
        assertEquals(Fuel.cost(9.876, 4.199), java.math.BigDecimal(9.876 * 4.199).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
    }
}
