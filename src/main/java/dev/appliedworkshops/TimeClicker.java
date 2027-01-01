package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEFluidKey;
import com.direwolf20.justdirethings.common.blockentities.ClickerT2BE;
import com.direwolf20.justdirethings.common.entities.TimeWandEntity;
import com.direwolf20.justdirethings.common.items.TimeWand;
import com.direwolf20.justdirethings.datagen.JustDireBlockTags;
import com.direwolf20.justdirethings.setup.Config;
import com.direwolf20.justdirethings.setup.Registration;
import com.direwolf20.justdirethings.util.MiscTools;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import org.jetbrains.annotations.Nullable;

/** Loaded only with Just Dire Things. Clicks the way its Advanced Clicker does with a wand of time, and leaves to the wand what comes of it. */
final class TimeClicker {
    /** As it comes out of the crafting grid. Its FE for a click, and the ticks between two of them, are what they are out in the world. */
    private static final ClickerT2BE PLAIN = new ClickerT2BE(BlockPos.ZERO, Registration.ClickerT2.get().defaultBlockState());
    static final int PERIOD = PLAIN.getTickSpeed(), COST = PLAIN.getStandardEnergyCost();
    /** Somebody new is never in creative mode, whatever the world is in. For whoever is, the wand costs nothing. */
    private static final GameProfile HAND = new GameProfile(UUID.fromString("5d1f0a3e-8f5b-4a57-9a43-6c1b5c0f7e21"), "[AppliedWorkshops]");

    private TimeClicker() {}

    static boolean allowed() { return Config.TIME_WAND_FAKE_PLAYER_ALLOWED.get(); }
    static Item item(boolean wand) { return wand ? Registration.TimeWand.get() : Registration.ClickerT2_ITEM.get(); }

    static boolean works(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return !state.is(JustDireBlockTags.NO_AUTO_CLICK) && MiscTools.isValidTickAccelBlock(level, state, level.getBlockEntity(pos));
    }

    private record Price(int energy, int fluid) {}
    /** Null if it gets no faster: that is as much as there is, or more than a wand can hold. */
    private static @Nullable Price price(FakePlayer hand, ItemStack wand, int speed) {
        if (speed > Config.logBase2(Config.TIME_WAND_MAX_MULTIPLIER.get())) return null;
        int rate = (int) TimeWandEntity.calculateAccelRate(speed);
        var price = new Price(TimeWand.calculateFECost(hand, rate), TimeWand.calculateFluidCost(hand, rate));
        return price.energy > wand.getCapability(Capabilities.EnergyStorage.ITEM).getMaxEnergyStored()
                || price.fluid > wand.getCapability(Capabilities.FluidHandler.ITEM).getTankCapacity(0) ? null : price;
    }
    private static int speed(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(TimeWandEntity.class, new AABB(pos)).stream().findFirst().map(TimeWandEntity::getTickSpeed).orElse(0);
    }

    /**
     * One click. Only what the wand lacks for just this one goes into it, or some dozens of them would hold all the Time Fluid that there is. It is used up right
     * away. If anything goes wrong, all that has gone in is still in there.
     */
    static void click(CoreBlockEntity core, WorkshopPower power, ServerLevel level, BlockPos pos, Boost boost) {
        var hand = FakePlayerFactory.get(level, HAND);
        var wand = boost.wand;
        var price = price(hand, wand, speed(level, pos) + 1);
        boost.lacks = 0;
        if (price != null) {
            var battery = wand.getCapability(Capabilities.EnergyStorage.ITEM);
            var tank = wand.getCapability(Capabilities.FluidHandler.ITEM);
            int energy = Math.max(0, price.energy - battery.getEnergyStored()), fluid = Math.max(0, price.fluid - tank.getFluidInTank(0).getAmount());
            var grid = core.network().grid();
            var me = grid == null || !grid.getEnergyService().isNetworkPowered() ? null : grid.getStorageService().getInventory();
            var key = AEFluidKey.of(Registration.TIME_FLUID_SOURCE.get());
            if (!power.has(COST + energy)) boost.lacks |= ClickBoost.POWER;
            if (fluid > 0 && (me == null || me.extract(key, fluid, Actionable.SIMULATE, core.network().source()) < fluid)) boost.lacks |= ClickBoost.FLUID;
            if (boost.lacks == 0) {
                if (fluid > 0) {
                    int got = (int) me.extract(key, fluid, Actionable.MODULATE, core.network().source());
                    tank.fill(new FluidStack(Registration.TIME_FLUID_SOURCE.get(), got), FluidAction.EXECUTE);
                }
                power.spend(battery.receiveEnergy(energy, false));
                if (((TimeWand) wand.getItem()).spawnEntity(level, hand, pos, wand)) power.spend(COST);
                core.dirty();
            }
        }
        boost.wants = wants(hand, wand, speed(level, pos) + 1);
    }
    /** What the core should have in store for the next click. After the fastest one it all begins again. */
    private static int wants(FakePlayer hand, ItemStack wand, int speed) {
        var price = price(hand, wand, speed);
        if (price == null) return speed == 1 ? 0 : wants(hand, wand, 1);
        return COST + Math.max(0, price.energy - wand.getCapability(Capabilities.EnergyStorage.ITEM).getEnergyStored());
    }
}
