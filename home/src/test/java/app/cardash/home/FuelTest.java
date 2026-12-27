package app.cardash.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FuelTest {
    @Test public void nothingLoggedYet() {
        Fuel f = Fuel.parse("");
        assertEquals(-1, f.range(100), 0);
        assertFalse(f.measured());
    }

    @Test public void usesTheUsualMileageUntilTwoFullTanks() {
        Fuel f = Fuel.parse("");
        f.add(1, 30, 3000, 1000, true);
        assertEquals(40, f.left(1000), .001);
        assertEquals(600, f.range(1000), .001);
        assertEquals(450, f.range(1150), .001);
        f.add(2, 10, 1000, 1200, false); // A part refuel in between counts as fuel, not as a measuring point.
        assertFalse(f.measured());
        f.add(3, 15, 1500, 1500, true);
        assertTrue(f.measured());
        assertEquals(500 / 25.0, f.kmpl(), .001);
    }

    @Test public void neverBelowEmptyOrAboveFull() {
        Fuel f = Fuel.parse("");
        f.add(1, 5, 500, 0, false);
        assertEquals(9, f.left(0), .001);
        assertEquals(0, f.left(9999), 0);
        f.add(2, 100, 500, 0, false);
        assertEquals(40, f.left(0), .001);
    }

    @Test public void ignoresImpossibleMileage() {
        Fuel f = Fuel.parse("");
        f.add(1, 30, 1, 0, true);
        f.add(2, 30, 1, 51, true); // 1.7 km per litre: GPS was off.
        assertFalse(f.measured());
    }

    @Test public void savesAndReads() {
        Fuel f = Fuel.parse("");
        f.tank = 35;
        f.add(5, 20.5, 2100.25, 12.5, true);
        f.add(9, 3, 300, 40, false);
        Fuel g = Fuel.parse(f.save());
        assertEquals(35, g.tank, 0);
        assertEquals(2, g.fills.size());
        assertEquals(f.left(50), g.left(50), .01);
        assertEquals(300, g.spentSince(6), 0);
        assertEquals(1, Fuel.parse(f.save() + "\nbroken 1 x 2 3 4").fills.size() - 1);
    }
}
