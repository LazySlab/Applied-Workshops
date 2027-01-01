package dev.appliedworkshops;

import dev.appliedworkshops.AssetTests.Rig;
import dev.appliedworkshops.CoreMenu.Request;
import dev.appliedworkshops.CoreMenu.Tab;
import dev.appliedworkshops.CoreMenu.Update;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** The client counts what it sends, and every page tells how much of that it is an answer to. If the two ever came to differ, it would wait for good. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class LagTests {
    private static final int FACES = Tab.FACES.ordinal();

    /** All that the client sends, and the pages that it gets. */
    private static final class Talk {
        final Rig r;
        final CoreMenu menu;
        final List<Update> told = new ArrayList<>();
        int sent;

        Talk(GameTestHelper h) {
            r = new Rig(h);
            r.owner.connection = new ServerGamePacketListenerImpl(r.level.getServer(), new Connection(PacketFlow.SERVERBOUND), r.owner) {
                @Override public void send(Packet<?> packet) { send(packet, null); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                    if (!(packet instanceof ClientboundCustomPayloadPacket custom) || !custom.getIdentifier().equals(AppliedWorkshops.id("main"))) return;
                    var data = custom.getData();
                    if (data.readUnsignedByte() != 1) return;
                    var update = new Update(data);
                    if (!update.snapshot().getString("tab").equals(Tab.SEARCH.name())) told.add(update);
                }
            };
            menu = r.menu();
            tick();
        }
        Request request(String op, int slot, int arg) { return new Request(menu.containerId, menu.session, r.room.id, op, r.shop.id, slot, arg, "", null); }
        void tick() {
            r.owner.tickCount++;
            menu.broadcastChanges();
        }
        /** It takes that many ticks at most until the client knows that they have arrived. After that there is nothing more to say. */
        void hears(int ticks, List<Request> requests) {
            told.clear();
            for (var request : requests) menu.handle(r.owner, request);
            sent += requests.size();
            for (int tick = 0; told.isEmpty() || told.get(told.size() - 1).count() != sent; tick++) {
                r.h.assertTrue(tick < ticks, "After " + tick + " ticks and " + sent + " requests it knows of " + told.stream().map(Update::count).toList() + ". The last one was " + requests.get(requests.size() - 1));
                tick();
            }
            told.clear();
            for (int i = 0; i < 25; i++) tick();
            r.h.assertTrue(told.isEmpty(), "Goes on " + told.size() + " times about " + requests.get(requests.size() - 1));
        }
        void hears(int ticks, Request request) { hears(ticks, List.of(request)); }
    }

    @GameTest(template = "empty")
    public static void nothingGoesUnheard(GameTestHelper h) {
        var t = new Talk(h);
        var view = t.request("view", 0, FACES);
        t.hears(0, view);
        t.hears(0, t.request("face", 0, 1));
        t.hears(0, t.request("nonsense", 0, 0));
        // Nobody does any of these, or says why not.
        t.hears(10, Collections.nCopies(40, view));
        for (int arg : new int[] {-1, Tab.values().length, Tab.SEARCH.ordinal()}) t.hears(10, t.request("view", 0, arg));
        t.hears(10, t.request("view", -1, FACES));
        t.hears(10, t.request("machines", 0, 0)); // Those are on another page.
        t.hears(10, new Request(view.id(), view.session(), UUID.randomUUID(), "face", view.workshop(), 0, 0, "", null));
        h.succeed();
    }

    /** Whoever has just made one does not know which one that is, and goes on to another of its pages. */
    @GameTest(template = "empty")
    public static void whereverThatLeads(GameTestHelper h) {
        var t = new Talk(h);
        var view = t.request("view", 0, FACES);
        t.hears(0, List.of(view, t.request("create", 0, 0), new Request(view.id(), view.session(), view.room(), "view", CoreMenu.NONE, 0, Tab.SUPPLIES.ordinal(), "", null)));
        var made = t.r.room.workshops.get(t.r.room.workshops.size() - 1);
        h.assertTrue(made != t.r.shop && t.menu.view.getString("tab").equals(Tab.SUPPLIES.name()) && t.menu.view.getCompound("selected").getUUID("id").equals(made.id), "It shows " + t.menu.view);
        h.succeed();
    }

    /** What it searches goes on all the time, and before this there may have been another menu. */
    @GameTest(template = "empty")
    public static void nothingElseCounts(GameTestHelper h) {
        var t = new Talk(h);
        var view = t.request("view", 0, FACES);
        t.menu.handle(t.r.owner, t.request("scan", 0, 0));
        t.menu.handle(t.r.owner, new Request(view.id(), UUID.randomUUID(), view.room(), "view", view.workshop(), 0, FACES, "", null));
        t.menu.handle(t.r.owner, new Request(view.id() + 1, view.session(), view.room(), "view", view.workshop(), 0, FACES, "", null));
        t.hears(0, view);
        h.succeed();
    }
}
