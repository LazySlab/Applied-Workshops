package dev.appliedworkshops;

import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEItemKey;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.core.network.serverbound.SwitchGuisPacket;
import appeng.menu.me.crafting.CraftAmountMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.IntSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** What a click installs comes out of the bag or out of ME. If there is none, it can be ordered in the window that AE2's terminals have for that. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class OrderTests {
    private static final AEItemKey COBBLE = AEItemKey.of(Items.COBBLESTONE), INSCRIBER = AEItemKey.of(AEBlocks.INSCRIBER), SPEED = AEItemKey.of(AEItems.SPEED_CARD);
    private static final AEItemKey PROVIDER = AEItemKey.of(AEBlocks.PATTERN_PROVIDER), SMALL = AEItemKey.of(AEItems.SPATIAL_2_CELL_COMPONENT), MEDIUM = AEItemKey.of(AEItems.SPATIAL_16_CELL_COMPONENT);

    /** One click, the page that it is on, what it installs, and how many of that are in. */
    record Part(String op, int slot, int arg, Tab tab, ItemStack stack, IntSupplier in, Runnable out) {
        AEItemKey key() { return AEItemKey.of(stack); }
        @Override public String toString() { return op + " " + slot; }
    }

    /** A core with storage and two crafting CPUs. Its owner has a connection, as AE2 opens no windows for anybody else. A second workshop knows the patterns. */
    static final class Site {
        final GameTestHelper h;
        final AutoRig rig;
        final AssetTests.Rig r;
        final ServerPlayer user;
        final Workshop maker = new Workshop("Maker");
        /** The last thing that he was told. */
        Component told;

        Site(GameTestHelper h) {
            this.h = h;
            rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
            r = rig.r;
            user = new ServerPlayer(r.level.getServer(), r.level, r.owner.getGameProfile(), ClientInformation.createDefault());
            user.connection = new ServerGamePacketListenerImpl(r.level.getServer(), new Connection(PacketFlow.SERVERBOUND), user, CommonListenerCookie.createInitial(user.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                    if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof CoreMenu.Update update && update.error() != null) told = update.error();
                    else if (packet instanceof ClientboundSystemChatPacket chat) told = chat.content();
                }
            };
            user.setPos(r.owner.position());
            var core = r.core.getBlockPos();
            for (var pos : List.of(core.east(2), core.west())) r.level.setBlockAndUpdate(pos, AEBlocks.CRAFTING_STORAGE_4K.block().defaultBlockState());
            r.room.workshops.add(maker);
            rig.upload(maker, "minecraft:furnace", tile -> {}); // Without fuel it keeps what it is given.
            r.level.removeBlock(r.top, false);
        }

        /** Everything that a click installs, but for whole machines. */
        List<Part> parts() {
            var all = new ArrayList<Part>();
            var in = r.room.upgrades;
            all.add(new Part("provider", 0, 1, Tab.PATTERNS, AEBlocks.PATTERN_PROVIDER.stack(), () -> r.shop.providers, () -> r.shop.resize(0)));
            all.add(new Part("bus", 0, 1, Tab.SUPPLIES, AEParts.EXPORT_BUS.stack(), () -> r.shop.bus.getCount(), () -> r.shop.bus = ItemStack.EMPTY));
            for (int i = 0; i < 3; i++) {
                int slot = i;
                all.add(new Part("upgrade", i, 1, Tab.UPGRADES, new ItemStack(CoreActions.COMPONENTS.get(i)), () -> in.get(slot).getCount(), () -> in.set(slot, ItemStack.EMPTY)));
            }
            for (int i = 0; i < 2; i++) {
                int slot = i;
                all.add(new Part("card", i, 0, Tab.SUPPLIES, new ItemStack(Workshop.CARDS.get(i)), () -> r.shop.cards.get(slot).getCount(), () -> r.shop.cards.set(slot, ItemStack.EMPTY)));
            }
            if (!CoreMenu.ownCard().isEmpty()) all.add(new Part("own_card", 0, 0, Tab.FACES, CoreMenu.ownCard(), () -> in.get(Room.INDUCTION).getCount(), () -> in.set(Room.INDUCTION, ItemStack.EMPTY)));
            return all;
        }

        /** One cobblestone each. */
        void patterns(AEItemKey... products) {
            maker.resize(1);
            for (int i = 0; i < products.length; i++) maker.patterns.set(i, Cpu.pattern(Cpu.of(products[i], 1), Cpu.of(COBBLE, 1)));
            r.core.changed();
        }
        ICraftingService service() { return r.core.network().grid().getCraftingService(); }
        /** AE2 knows the patterns and has counted the cobblestone. */
        void ready(AEItemKey... products) {
            h.assertTrue(service().getCpus().size() == 2, "Waiting for the CPUs");
            for (var product : products) h.assertTrue(service().isCraftable(product), "Waiting for the pattern of " + product);
            h.assertTrue(r.core.network().grid().getStorageService().getCachedInventory().get(COBBLE) == rig.count(COBBLE), "Waiting for the count");
        }

        CoreMenu menu() {
            if (!(user.containerMenu instanceof CoreMenu)) r.core.open(user);
            h.assertTrue(user.containerMenu instanceof CoreMenu, "The core does not open");
            return (CoreMenu) user.containerMenu;
        }
        void send(String op, int slot, int arg, String text) { send(r.shop.id, op, slot, arg, text); }
        void send(UUID group, String op, int slot, int arg, String text) {
            var menu = menu();
            user.tickCount++; // There are only so many requests in a tick.
            told = null;
            menu.handle(user, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, op, group, slot, arg, text, null));
        }
        void go(Tab tab, int row) { send("view", row, tab.ordinal(), ""); }
        void click(Part part) { send(part.op, part.slot, part.arg, ""); }

        CraftConfirmMenu window() {
            h.assertTrue(user.containerMenu instanceof CraftConfirmMenu, "No window to order in, but " + user.containerMenu + ", told " + told);
            return (CraftConfirmMenu) user.containerMenu;
        }
        /** Waits for AE2's plan and presses "Start". */
        GameTestSequence start(GameTestSequence steps, AEItemKey what, long amount) {
            return steps.thenWaitUntil(() -> {
                window().broadcastChanges();
                h.assertTrue(window().getPlan() != null, "Waiting for the plan");
            }).thenExecute(() -> {
                var window = window();
                h.assertTrue(!window.getPlan().isSimulation(), "Something is missing for " + what);
                window.startJob();
                h.assertTrue(user.containerMenu != window && jobs(what) == amount, "Ordered " + jobs(what) + " of " + what + ", " + window.submitError);
            });
        }
        long jobs(AEItemKey what) {
            return service().getCpus().stream().map(ICraftingCPU::getJobStatus).filter(job -> job != null && what.equals(job.crafting().what())).mapToLong(job -> job.crafting().amount()).sum();
        }
        Container furnace() { return (Container) r.storage.getBlockEntity(maker.machines.getFirst().pos); }
        /** The stone has arrived, and out come these. */
        GameTestSequence make(GameTestSequence steps, AEItemKey what, int amount) {
            return steps.thenWaitUntil(() -> h.assertTrue(furnace().countItem(Items.COBBLESTONE) == amount, "Waiting for the stone for " + what)).thenExecute(() -> {
                furnace().clearContent();
                rig.stock(what, amount);
                h.assertTrue(jobs(what) == 0 && rig.count(what) == amount, "Not done yet: " + jobs(what) + ", " + rig.count(what));
            });
        }
        void back(Tab tab) {
            user.containerMenu.broadcastChanges(); // As in every tick.
            h.assertTrue(user.containerMenu instanceof CoreMenu menu && menu.stillValid(user) && menu.view.getString("tab").equals(tab.name()), "Back at " + user.containerMenu + ", not on " + tab);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void bagFirstThenStorage(GameTestHelper h) {
        var s = new Site(h);
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> {
            var bag = s.user.getInventory();
            for (var part : s.parts()) {
                if (part.op.equals("card")) s.r.shop.bus = AEParts.EXPORT_BUS.stack();
                bag.setItem(20, part.stack.copy());
                s.rig.stock(part.key(), 1);
                s.click(part);
                h.assertTrue(part.in.getAsInt() == 1 && bag.isEmpty() && s.rig.count(part.key()) == 1 && s.told == null, part + ": the one in the bag goes first, " + s.told);
                part.out.run();
                s.click(part);
                h.assertTrue(part.in.getAsInt() == 1 && s.rig.count(part.key()) == 0 && s.told == null, part + ": there is one in ME, " + s.told);
                part.out.run();
                s.click(part);
                h.assertTrue(part.in.getAsInt() == 0 && s.user.containerMenu instanceof CoreMenu && s.told != null && !s.told.equals(Order.ASKED), part + ": there is none, nor a pattern, " + s.told);
                // What is in the hand goes in before anything else, and a slot takes only one card.
                bag.setItem(20, part.stack.copy());
                s.menu().setCarried(part.stack.copyWithCount(3));
                s.click(part);
                h.assertTrue(part.in.getAsInt() == 1 && s.menu().getCarried().getCount() == 2 && bag.getItem(20).getCount() == 1, part + ": not from the hand");
                if (part.op.endsWith("card")) s.click(part);
                h.assertTrue(part.in.getAsInt() == 1 && s.menu().getCarried().getCount() == 2 && bag.getItem(20).getCount() == 1, part + ": a second one");
                s.menu().setCarried(ItemStack.EMPTY);
                bag.clearContent();
                part.out.run();
            }
            s.r.shop.bus = ItemStack.EMPTY;
            s.rig.stock(AEItemKey.of(AEItems.FUZZY_CARD), 1);
            s.send("card", 1, 0, "");
            h.assertTrue(s.told != null && s.rig.count(AEItemKey.of(AEItems.FUZZY_CARD)) == 1, "Without a bus there is no slot for it");
            for (int slot : new int[] {-1, 2, 3, 40}) {
                s.send("card", slot, 0, "");
                h.assertTrue(AppliedWorkshops.message("invalid").equals(s.told), "Accepted slot " + slot);
            }
        }).thenSucceed();
    }

    /** From the click on an empty slot to the part in it, for each of them. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void orderedStartedAndInstalled(GameTestHelper h) {
        var s = new Site(h);
        var parts = s.parts();
        var products = parts.stream().map(Part::key).toArray(AEItemKey[]::new);
        s.patterns(products);
        var bag = s.user.getInventory();
        var steps = h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(products));
        for (var part : parts) {
            steps.thenExecute(() -> {
                if (part.op.equals("card")) s.r.shop.bus = AEParts.EXPORT_BUS.stack();
                s.go(part.tab, 0);
                boolean full = !part.op.equals("upgrade"); // That one wants an empty hand.
                if (full) s.menu().setCarried(new ItemStack(Items.DIAMOND, 5));
                s.click(part);
                s.window();
                h.assertTrue(part.in.getAsInt() == 0 && s.told == null, part + ": something has happened before it was paid for, " + s.told);
                h.assertTrue(bag.countItem(Items.DIAMOND) == (full ? 5 : 0), part + ": what was in his hand is gone");
                bag.clearContent();
            });
            s.start(steps, part.key(), 1).thenExecute(() -> {
                s.back(part.tab);
                h.assertTrue(Order.ASKED.equals(s.told), part + ": nobody tells him to click again, but " + s.told);
            });
            s.make(steps, part.key(), 1).thenExecute(() -> {
                s.click(part);
                h.assertTrue(part.in.getAsInt() == 1 && s.rig.count(part.key()) == 0 && s.told == null, part + ": it was not installed, " + s.told);
                part.out.run();
            });
        }
        steps.thenSucceed();
    }

    /** A machine and its upgrades are ordered one after the other. If one of them has no pattern, the others are of no use. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void allThatAnotherMachineTakes(GameTestHelper h) {
        var s = new Site(h);
        var machine = s.rig.upload(s.r.shop, "ae2:inscriber", tile -> ((IUpgradeableObject) tile).getUpgrades().addItems(AEItems.SPEED_CARD.stack(3)));
        s.r.level.removeBlock(s.r.top, false);
        String id = machine.id.toString();
        var bag = s.user.getInventory();
        s.patterns(INSCRIBER);
        var steps = h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(INSCRIBER)).thenExecute(() -> {
            bag.setItem(3, AEItems.SPEED_CARD.stack());
            h.assertTrue(offer(s, INSCRIBER).getBoolean("made") && !offer(s, SPEED).getBoolean("made"), "The button says " + offer(s, INSCRIBER) + offer(s, SPEED));
            s.send("clone", 0, 1, id);
            h.assertTrue(s.user.containerMenu instanceof CoreMenu && s.r.room.used() == 2 && s.told != null && s.told.toString().contains("inscriber") && s.told.toString().contains("speed_card") && s.told.toString().contains("×2"),
                    "One of them cannot be made, and he is told " + s.told);
            s.patterns(INSCRIBER, SPEED);
        }).thenWaitUntil(() -> s.ready(INSCRIBER, SPEED)).thenExecute(() -> {
            h.assertTrue(offer(s, SPEED).getBoolean("made") && offer(s, SPEED).getInt("have") == 1, "The button says " + offer(s, SPEED));
            s.send("clone", 0, 0, id);
            h.assertTrue(s.r.room.used() == 2 && bag.countItem(AEItems.SPEED_CARD.asItem()) == 1, "He has paid without getting anything");
        });
        s.start(steps, INSCRIBER, 1);
        s.start(steps, SPEED, 2).thenExecute(() -> {
            s.back(Tab.PATTERNS);
            h.assertTrue(s.menu().place().machine().equals(CoreMenu.NONE), "That was the last screen, and here he has not clicked anything");
        });
        steps.thenWaitUntil(() -> h.assertTrue(s.furnace().countItem(Items.COBBLESTONE) == 3, "Waiting for the stone"));
        steps.thenExecute(() -> {
            s.rig.stock(INSCRIBER, 1);
            s.rig.stock(SPEED, 2);
            h.assertTrue(!offer(s, SPEED).contains("made") && offer(s, SPEED).getInt("have") == 3, "The button says " + offer(s, SPEED));
            s.send("clone", 0, 1, id);
            h.assertTrue(s.told == null && s.r.room.used() == 3 && bag.isEmpty() && s.rig.count(INSCRIBER) == 0 && s.rig.count(SPEED) == 0, "Not built, " + s.told);
        }).thenSucceed();
    }
    /** What the button for another machine says about this part of it. */
    private static CompoundTag offer(Site s, AEItemKey part) {
        var needs = CoreSnapshot.capture(s.r.core, s.user, Tab.PATTERNS, s.r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0).getList("copy", Tag.TAG_COMPOUND);
        return needs.stream().map(CompoundTag.class::cast).filter(line -> line.getCompound("key").equals(part.toTagGeneric(s.user.registryAccess()))).findFirst().orElseThrow();
    }

    /** Shift builds as many as there are parts for, and that is no reason to order more. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void asManyAsThereAre(GameTestHelper h) {
        var s = new Site(h);
        String id = s.rig.upload(s.r.shop, "ae2:inscriber", tile -> {}).id.toString();
        s.r.level.removeBlock(s.r.top, false);
        s.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(2));
        s.patterns(INSCRIBER);
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(INSCRIBER)).thenExecute(() -> {
            s.rig.stock(INSCRIBER, 2);
            s.user.getInventory().setItem(0, AEBlocks.INSCRIBER.stack());
            s.send("clone", 0, 0, id);
            h.assertTrue(s.told == null && s.user.containerMenu instanceof CoreMenu && s.r.room.used() == 5 && s.rig.count(INSCRIBER) == 0, "Built " + s.r.room.used() + ", " + s.told);
            s.send("clone", 0, 0, id);
            s.window();
            h.assertTrue(s.r.room.used() == 5, "Built from nothing");
            // With no bay left, there is no point in ordering any.
            s.user.closeContainer();
            for (int i = s.r.room.used(); i < s.r.room.capacity(); i++) s.r.shop.machines.add(new Machine(s.r.shop.machines.getFirst().pos, Direction.NORTH, new ItemStack(Items.FURNACE)));
            s.send("clone", 0, 1, id);
            h.assertTrue(AppliedWorkshops.message("bays_full").equals(s.told) && s.user.containerMenu instanceof CoreMenu, "The core is full, and he gets " + s.told);
            while (s.r.shop.machines.size() > 4) s.r.shop.machines.removeLast();
        }).thenSucceed();
    }

    /** Wherever he has gone from there, he comes back to the row that he was at. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void rightWhereHeWas(GameTestHelper h) {
        var s = new Site(h);
        var provider = AEItemKey.of(AEBlocks.PATTERN_PROVIDER);
        var card = AEItemKey.of(AEItems.FUZZY_CARD);
        var component = AEItemKey.of(AEItems.SPATIAL_16_CELL_COMPONENT);
        s.patterns(provider, card, component);
        s.r.shop.resize(12);
        Collections.reverse(s.r.room.workshops); // Twelve strict channels are more than there are, and the pattern needs one of them.
        s.r.shop.bus = AEParts.EXPORT_BUS.stack();
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(provider, card, component)).thenExecute(() -> {
            s.send("rows", 0, 0, "");
            s.go(Tab.PATTERNS, 7);
            h.assertTrue(s.menu().view.getInt("page") == 7, "Shows " + s.menu().view.getInt("page"));
            s.send("provider", 0, 1, "");
            // "Cancel" leads to the window for the amount, and the arrow in there to where he came from.
            s.window().goBack();
            h.assertTrue(s.user.containerMenu instanceof CraftAmountMenu amount && amount.getWhatToCraft().what().equals(provider) && amount.getWhatToCraft().amount() == 1, "Not asked how many");
            SwitchGuisPacket.returnToParentMenu().handleOnServer(s.user);
            s.back(Tab.PATTERNS);
            h.assertTrue(s.menu().view.getInt("page") == 7 && s.r.shop.providers == 12 && s.told == null, "Back at row " + s.menu().view.getInt("page") + ", " + s.told);
            // Neither of these is what the core would open with.
            for (var other : List.of(Tab.UPGRADES, Tab.SUPPLIES)) {
                s.go(other, 0);
                s.send(other == Tab.UPGRADES ? "upgrade" : "card", 1, 1, "");
                s.window().goBack();
                SwitchGuisPacket.returnToParentMenu().handleOnServer(s.user);
                s.back(other);
                h.assertTrue(s.menu().view.getCompound("selected").getUUID("id").equals(s.r.shop.id), "In another workshop");
                s.r.room.visit(s.user).tab = Tab.PATTERNS;
            }
            // But whoever has closed that window comes anew.
            s.go(Tab.UPGRADES, 0);
            s.send("upgrade", 1, 1, "");
            s.window();
            s.user.closeContainer();
            s.go(Tab.PATTERNS, 0);
            s.user.closeContainer();
            s.menu();
            s.user.tickCount += 20;
            s.menu().broadcastChanges();
            s.back(Tab.PATTERNS);
        }).thenSucceed();
    }

    /** Not even an empty workshop has to be there, let alone the one that he was in: the one made for what he has marked goes as soon as he leaves. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void onTheSamePageWithoutTheWorkshop(GameTestHelper h) {
        var s = new Site(h);
        s.patterns(MEDIUM);
        s.rig.upload(s.r.shop, "minecraft:furnace", tile -> {});
        s.r.level.removeBlock(s.r.top, false);
        s.r.room.visit(s.user).workshop = s.r.shop.id;
        var smoker = h.absolutePos(new BlockPos(10, 2, 10));
        s.r.level.setBlockAndUpdate(smoker, Blocks.SMOKER.defaultBlockState());
        var tool = new ItemStack(AreaTool.ITEM.get());
        s.user.setItemInHand(InteractionHand.MAIN_HAND, tool);
        var steps = h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(MEDIUM)).thenExecute(() -> {
            var refused = AreaTool.mark(s.user, tool, smoker);
            h.assertTrue(AreaTool.frame(tool) != null, "Not marked: " + refused);
            s.menu();
            s.user.tickCount += 20;
            s.menu().broadcastChanges();
            var free = s.menu().view.getCompound("selected").getUUID("id");
            h.assertTrue(!free.equals(s.r.shop.id) && !free.equals(s.maker.id), "No workshop of its own for what is marked");
            // Too few bays for it.
            s.send(free, "view", 0, Tab.UPGRADES.ordinal(), "");
            s.send(free, "upgrade", 1, 1, "");
        });
        s.start(steps, MEDIUM, 1).thenExecute(() -> {
            s.back(Tab.UPGRADES);
            h.assertTrue(Order.ASKED.equals(s.told), "Told " + s.told);
            s.service().getCpus().forEach(ICraftingCPU::cancelJob);
            s.user.closeContainer();
            tool.setCount(0);
            var none = List.copyOf(s.r.room.workshops);
            s.r.room.workshops.clear();
            s.send(CoreMenu.NONE, "view", 0, Tab.UPGRADES.ordinal(), "");
            s.r.core.leave(s.user);
            s.user.doCloseContainer();
            s.r.core.returnToMainMenu(s.user, null);
            s.user.tickCount += 20;
            s.back(Tab.UPGRADES);
            s.r.room.workshops.addAll(none);
        }).thenSucceed();
    }

    /** The machine that he wanted another one of is still the one that is picked. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void theSameMachineIsPicked(GameTestHelper h) {
        var s = new Site(h);
        var machine = s.rig.upload(s.r.shop, "ae2:inscriber", tile -> {});
        s.r.level.removeBlock(s.r.top, false);
        s.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(2));
        s.patterns(INSCRIBER);
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(INSCRIBER)).thenExecute(() -> {
            s.go(Tab.PATTERNS, 0);
            var menu = s.menu();
            s.send("clone", 0, 1, machine.id.toString());
            s.window();
            h.assertTrue(menu.place().machine().equals(machine.id) && menu.place().workshop().equals(s.r.shop.id), "Remembers " + menu.place());
        }).thenSucceed();
    }

    /** Whatever goes wrong, ME still has what it had. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void nothingLeavesStorageForNothing(GameTestHelper h) {
        var s = new Site(h);
        var small = AEItems.SPATIAL_2_CELL_COMPONENT;
        var large = AEItemKey.of(AEItems.SPATIAL_128_CELL_COMPONENT);
        var provider = AEItemKey.of(AEBlocks.PATTERN_PROVIDER);
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> {
            int limit = s.r.room.componentLimit();
            var bag = s.user.getInventory();
            s.r.room.upgrades.set(0, small.stack(limit));
            for (int i = 0; i < bag.items.size(); i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
            s.rig.stock(large, 1);
            s.rig.stock(provider, 1);
            s.send("upgrade", 2, 1, "");
            h.assertTrue(AppliedWorkshops.message("inventory_full").equals(s.told) && s.rig.count(large) == 1 && s.r.room.upgrades.get(0).getCount() == limit && s.r.room.upgrades.get(2).isEmpty(),
                    "There is no room for the small one that it replaces, " + s.told);
            s.send("provider", 0, 1, "");
            h.assertTrue(s.told == null && s.r.shop.providers == 1 && s.rig.count(provider) == 0, "This one replaces nothing, " + s.told);
            bag.setItem(5, ItemStack.EMPTY);
            s.send("upgrade", 2, 1, "");
            h.assertTrue(s.told == null && s.rig.count(large) == 0 && s.r.room.upgrades.get(2).getCount() == 1 && s.r.room.upgrades.get(0).getCount() == limit - 1 && ItemStack.matches(bag.getItem(5), small.stack()),
                    "Now there is, " + s.told);
            s.rig.stock(provider, 1);
            s.r.shop.resize(256);
            s.send("provider", 0, 1, "");
            h.assertTrue(s.told != null && s.r.shop.providers == 256 && s.rig.count(provider) == 1, "One too many");
            s.r.shop.resize(0);
        }).thenSucceed();
    }

    /** He is told to click again once it is done, but nobody can see from here when that is. Too early a click must not make another one. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void clickedAgainTooEarly(GameTestHelper h) {
        var s = new Site(h);
        String id = s.rig.upload(s.r.shop, "ae2:inscriber", tile -> ((IUpgradeableObject) tile).getUpgrades().addItems(AEItems.SPEED_CARD.stack(3))).id.toString();
        s.r.level.removeBlock(s.r.top, false);
        s.patterns(PROVIDER, INSCRIBER, SPEED);
        var bag = s.user.getInventory();
        var steps = h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(PROVIDER, INSCRIBER, SPEED)).thenExecute(() -> s.send("provider", 0, 1, ""));
        s.start(steps, PROVIDER, 1).thenExecute(() -> {
            s.send("provider", 0, 1, "");
            h.assertTrue(s.user.containerMenu instanceof CoreMenu && s.told == Order.UNDERWAY && s.r.shop.providers == 0, "It is still being made. He is at " + s.user.containerMenu + ", told " + s.told);
            s.service().getCpus().forEach(ICraftingCPU::cancelJob);
            bag.setItem(3, AEItems.SPEED_CARD.stack(3));
            s.send("clone", 0, 1, id);
        });
        s.start(steps, INSCRIBER, 1).thenExecute(() -> {
            s.send("clone", 0, 1, id);
            h.assertTrue(s.user.containerMenu instanceof CoreMenu && s.told == Order.UNDERWAY && s.r.room.used() == 2, "Only the machine is missing, and that is being made. He is told " + s.told);
            // Now the cards are gone as well, and nobody makes any.
            bag.clearContent();
            s.send("clone", 0, 1, id);
        });
        s.start(steps, SPEED, 3).thenExecute(() -> {
            s.back(Tab.PATTERNS);
            h.assertTrue(s.jobs(INSCRIBER) == 1, "Another machine as well: " + s.jobs(INSCRIBER));
            s.send("clone", 0, 1, id);
            h.assertTrue(s.user.containerMenu instanceof CoreMenu && s.told == Order.UNDERWAY, "All of it is being made, and he is told " + s.told);
            // One out of three is not enough.
            s.service().getCpus().forEach(ICraftingCPU::cancelJob);
            s.rig.stock(INSCRIBER, 1);
            bag.setItem(3, AEItems.SPEED_CARD.stack(2));
            s.send("clone", 0, 1, id);
        });
        s.start(steps, SPEED, 1).thenExecute(() -> {
            bag.clearContent();
            s.send("clone", 0, 1, id);
            h.assertTrue(s.user.containerMenu instanceof CraftConfirmMenu, "He needs three of them, and one is being made. He is told " + s.told);
        }).thenSucceed();
    }

    /** With a shift-click he says which one he means. If that will not do, there are others in his bag, but he has not asked for any out of ME. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void whatHeClicksInHisBag(GameTestHelper h) {
        var s = new Site(h);
        s.patterns(SMALL);
        var bag = s.user.getInventory();
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(SMALL)).thenExecute(() -> {
            var named = SMALL.toStack(5);
            named.set(DataComponents.CUSTOM_NAME, Component.literal("Mine"));
            bag.setItem(9, named);
            s.go(Tab.UPGRADES, 0);
            for (int stored : new int[] {0, 20}) {
                if (stored > 0) s.rig.stock(SMALL, stored);
                s.told = null;
                s.menu().quickMoveStack(s.user, 0);
                h.assertTrue(s.user.containerMenu instanceof CoreMenu && s.told != null && s.r.room.upgrades.getFirst().isEmpty() && s.rig.count(SMALL) == stored && bag.getItem(9).getCount() == 5,
                        "He has clicked renamed ones, and gets " + s.r.room.upgrades.getFirst() + " with " + s.rig.count(SMALL) + " of " + stored + " left in ME, at " + s.user.containerMenu + ", told " + s.told);
            }
            bag.setItem(12, SMALL.toStack(2));
            s.menu().quickMoveStack(s.user, 0);
            h.assertTrue(s.r.room.upgrades.getFirst().getCount() == 2 && bag.getItem(12).isEmpty() && s.rig.count(SMALL) == 20 && bag.getItem(9).getCount() == 5, "Not the two in his bag, but " + s.r.room.upgrades.getFirst());
        }).thenSucceed();
    }

    /** As with every other button, what is in his hand goes first. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void anotherMachineOutOfHisHand(GameTestHelper h) {
        var s = new Site(h);
        String id = s.rig.upload(s.r.shop, "ae2:inscriber", tile -> ((IUpgradeableObject) tile).getUpgrades().addItems(AEItems.SPEED_CARD.stack(3))).id.toString();
        s.r.level.removeBlock(s.r.top, false);
        s.r.room.upgrades.set(0, SMALL.toStack(2));
        s.patterns(INSCRIBER);
        var bag = s.user.getInventory();
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(INSCRIBER)).thenExecute(() -> {
            s.menu().setCarried(INSCRIBER.toStack(3));
            bag.setItem(20, INSCRIBER.toStack(1));
            bag.setItem(3, SPEED.toStack(2));
            s.rig.stock(SPEED, 4);
            h.assertTrue(offer(s, INSCRIBER).getInt("have") == 4, "The button says " + offer(s, INSCRIBER));
            s.send("clone", 0, 0, id); // As many as there are cards for.
            h.assertTrue(s.told == null && s.r.room.used() == 4 && s.menu().getCarried().getCount() == 1 && bag.countItem(AEBlocks.INSCRIBER.asItem()) == 1 && bag.countItem(AEItems.SPEED_CARD.asItem()) == 0
                    && s.rig.count(SPEED) == 0, "Built " + s.r.room.used() + ", in his hand are " + s.menu().getCarried() + ", told " + s.told);
            // The last one in his hand.
            s.rig.stock(SPEED, 3);
            bag.clearContent();
            s.send("clone", 0, 1, id);
            h.assertTrue(s.told == null && s.r.room.used() == 5 && s.menu().getCarried().isEmpty() && s.rig.count(SPEED) == 0, "Built " + s.r.room.used() + ", in his hand are " + s.menu().getCarried() + ", told " + s.told);
        }).thenSucceed();
    }

    /** Something that he has clicked before is done only now. Whoever stands around may be sent off then, but there is nothing to take in this window. */
    @GameTest(template = "empty", timeoutTicks = 800, batch = "order window")
    public static void theWindowStaysOpen(GameTestHelper h) {
        var s = new Site(h);
        s.patterns(PROVIDER, INSCRIBER);
        String id = s.rig.upload(s.r.shop, "ae2:inscriber", tile -> {}).id.toString();
        s.r.level.removeBlock(s.r.top, false);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, s.r.level.getServer().getPlayerList(), "players");
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(PROVIDER, INSCRIBER)).thenExecute(() -> {
            s.r.level.setBlockAndUpdate(s.r.top, Blocks.SMOKER.defaultBlockState());
            s.send("provider", 0, 1, "");
            var window = s.window();
            players.add(s.user);
            try {
                s.r.ok(CoreActions.execute(s.user, s.r.core, "upload", s.r.shop.id, 0, 0, ""));
            } finally {
                players.remove(s.user);
            }
            h.assertTrue(s.user.containerMenu == window, "The window is gone, and he is at " + s.user.containerMenu);
            // But that late, nothing opens one either.
            s.user.closeContainer();
            var answer = CoreActions.execute(s.user, s.r.core, "clone", s.r.shop.id, 0, 1, id);
            h.assertTrue(s.user.containerMenu == s.user.inventoryMenu && answer != null && answer.toString().contains("inscriber"), "He has left the core, and is at " + s.user.containerMenu + ", told " + answer);
        }).thenSucceed();
    }

    /** The core may be gone by then, or too far away, and nobody else gets in through that door. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void noWayBack(GameTestHelper h) {
        var s = new Site(h);
        var provider = AEItemKey.of(AEBlocks.PATTERN_PROVIDER);
        s.patterns(provider);
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(provider)).thenExecute(() -> {
            var here = s.user.position();
            s.send("provider", 0, 1, "");
            s.window();
            s.user.setPos(here.add(40, 0, 0));
            SwitchGuisPacket.returnToParentMenu().handleOnServer(s.user);
            h.assertTrue(s.user.containerMenu == s.user.inventoryMenu, "From forty blocks away he is at " + s.user.containerMenu);
            s.user.setPos(here);
            s.send("provider", 0, 1, "");
            var window = s.window();
            s.r.level.removeBlock(s.r.core.getBlockPos(), false);
            window.broadcastChanges();
            h.assertTrue(!window.stillValid(s.user), "The window does not know that the core is gone");
            SwitchGuisPacket.returnToParentMenu().handleOnServer(s.user);
            h.assertTrue(s.user.containerMenu == s.user.inventoryMenu, "The core is gone, and he is at " + s.user.containerMenu);
        }).thenSucceed();
    }
}
