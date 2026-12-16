// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import eu.kodanetwork.mchost.model.ServerInstance;
import org.junit.Test;
import static org.junit.Assert.*;

public class RamBudgetTest {
    @Test public void ultraReservesNativeAndAndroidHeadroom() {
        assertEquals(10752, RamBudget.ceilingMb(12288, 512, true));
        assertEquals(9728, RamBudget.ceilingMb(12288, 2048, true));
        assertEquals(256, RamBudget.ceilingMb(1024, 1024, true));
        assertEquals(14336, RamBudget.ceilingMb(16384, 0, true));
    }

    @Test public void launchLimitIsTransientAndPreservesManualHeap() throws Exception {
        ServerInstance s = new ServerInstance("x", "Example", ServerInstance.Type.FORGE, "1.12.2", 1536, 25565, ".");
        s.setUltraPerformance(true);
        s.setUltraHeapMb(10752);
        assertEquals(10752, s.getRamMB());
        assertEquals("-Xmx10752M -Xms2048M", RamBudget.heapArgs(s));
        assertEquals(1536, s.toJson().getInt("ramMB"));
        s.setUltraPerformance(false);
        assertEquals("-Xmx1536M -Xms1536M", RamBudget.heapArgs(s));
    }

    @Test public void exclusiveUntilShutdownFinishes() {
        ServerInstance s = new ServerInstance();
        for (ServerInstance.State state : ServerInstance.State.values()) {
            s.state = state;
            switch (state) {
                case OFFLINE: case HIBERNATED: case CRASHED: assertFalse(RamBudget.occupiesDevice(s)); break;
                default: assertTrue(state.name(), RamBudget.occupiesDevice(s));
            }
        }
    }
}
