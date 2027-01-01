package dev.appliedworkshops;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AeNetworkTests {
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void cpuEnrichesSandInRoom(GameTestHelper helper) {
        var rig = new AeOrderRig(helper);
        rig.startOrder()
                .thenWaitUntil(rig::assertReturned)
                .thenIdle(30)
                .thenExecute(rig::assertReturned)
                .thenExecute(rig::withdrawAndClose)
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void disconnectedRoomKeepsOutputUntilReconnected(GameTestHelper helper) {
        var rig = new AeOrderRig(helper);
        rig.startOrder()
                .thenExecute(rig::disconnect)
                .thenWaitUntil(rig::assertOutputHeld)
                .thenIdle(40)
                .thenExecute(rig::assertOutputHeld)
                .thenExecute(rig::connect)
                .thenWaitUntil(rig::assertReturned)
                .thenIdle(40)
                .thenExecute(rig::assertReturned)
                .thenExecute(rig::withdrawAndClose)
                .thenSucceed();
    }
}
