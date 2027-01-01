package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.MEStorage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** A room owns its assets. The placeable core only carries the revocable binding. */
public final class Room {
    public final UUID id;
    public UUID owner, binding;
    public GlobalPos core;
    /** Where the last core stood, for its owner to tell his rooms apart. Unknown for rooms saved by older versions. */
    @Nullable GlobalPos lastCore;
    static final String UNNAMED = "ME";
    public String name = UNNAMED;
    public final List<Workshop> workshops = new ArrayList<>();
    /** Three kinds of components and the induction card. What comes after those is only left over from older versions. */
    public final List<ItemStack> upgrades = NonNullList.withSize(6, ItemStack.EMPTY);
    static final int CARDS = 4;
    static final int INDUCTION = 3;
    /** The {@link Marks} of installations that stand in the world again, by where their main block is. Most of them are only out to be changed. */
    final LinkedHashMap<GlobalPos, Marks.Left> away = new LinkedHashMap<>();
    record Known(UUID workshop, UUID shape) {}
    /** What was set last in each workshop for installations of one {@link Shape}, as if they stood the standard way. The latest change comes last. */
    final LinkedHashMap<Known, Marks> known = new LinkedHashMap<>();
    private static final int KNOWN = 64;
    public long energy;
    /** Souls brought by pipes. We take one for each installed surge, so their number is counted along every tick. */
    int souls;
    /** Rises with whatever comes in, moves on or leaves, see {@link Transit}. */
    long edition;
    /** The last move that the core has seen, if it knew better than the index what was on its way. */
    long lastMove;
    transient int surges;
    /** FE that its machines lack in this tick, and about as much as they have used in the last second. */
    public transient long powerDemand;
    transient long powerUsed;
    public transient int powerCursor;
    /** What a player was doing here. Forgotten when the server stops. */
    static final class Visit {
        /** Where he last looked, so reopening the core continues there. */
        CoreMenu.Tab tab = CoreMenu.Tab.DIRECTORY;
        UUID workshop = CoreMenu.NONE;
        /** All of that, when he has gone to order something. */
        @Nullable CoreMenu.Place left;
        /** The installation that he is just setting, until he turns away from it: see {@link Shape#leave}. */
        @Nullable Machine marked;
    }
    private final transient Map<UUID, Visit> visits = new HashMap<>();

    Room(UUID id, UUID owner, UUID binding) {
        this.id = id;
        this.owner = owner;
        this.binding = binding;
    }
    public static Room create(ServerLevel level, BlockPos corePos, UUID owner) {
        Room room = new Room(UUID.randomUUID(), owner, UUID.randomUUID());
        room.core = GlobalPos.of(level.dimension(), corePos.immutable());
        RoomStore.get(level).add(room);
        return room;
    }
    Visit visit(Player player) { return visits.computeIfAbsent(player.getUUID(), any -> new Visit()); }
    /** Whether this is where anybody else has looked last. */
    boolean visited(Workshop w, Player but) { return visits.entrySet().stream().anyMatch(visit -> !visit.getKey().equals(but.getUUID()) && visit.getValue().workshop.equals(w.id)); }
    /** His own, or that of somebody he plays with. Like anything of AE2's it is for everybody, but only those get it back once its core is gone. */
    boolean belongs(Player player) { return owner.equals(player.getUUID()) || Teams.together(owner, player.getUUID()); }
    /** Something has come in, moved on or left. The index gets to know, and long before that so does the chunk of the core. */
    void stir(ServerLevel any) {
        edition = Math.max(edition + 1, System.currentTimeMillis());
        RoomStore.get(any).setDirty();
        ServerLevel home = core == null ? null : any.getServer().getLevel(core.dimension());
        if (home != null) home.blockEntityChanged(core.pos());
    }
    void remember(Known like, Marks said) {
        known.remove(like); // The one that was said last comes last.
        if (!said.isEmpty()) known.put(like, said);
        if (known.size() > KNOWN) known.remove(known.keySet().iterator().next());
    }
    /** Bays taken. An installation takes several. */
    public int used() { return workshops.stream().flatMap(w -> w.machines.stream()).mapToInt(Machine::bays).sum(); }
    public int capacity() {
        return AppliedWorkshops.SMALL.get() * (1 + upgrades.get(0).getCount())
                + AppliedWorkshops.MEDIUM.get() * upgrades.get(1).getCount()
                + AppliedWorkshops.LARGE.get() * upgrades.get(2).getCount();
    }
    public int componentLimit() { return AppliedWorkshops.LIMIT.get(); }
    public int channelMode() { return AppliedWorkshops.CHANNELS.get(); }
    public boolean hasInductionCard() { return !upgrades.get(INDUCTION).isEmpty(); }
    /** The core used to take the cards for all of its busses. The network gets back those that none of them had any use for. */
    void returnCards(CoreBlockEntity core, MEStorage me, IActionSource source) {
        for (int i = CARDS; i < upgrades.size(); i++) {
            var card = AEItemKey.of(upgrades.get(i));
            if (card == null || me.insert(card, 1, Actionable.MODULATE, source) < 1) continue;
            upgrades.set(i, ItemStack.EMPTY);
            core.changed();
            MoveSaver.traded(this);
        }
    }
    /** Blank workshops do not count: every new core comes with one. */
    boolean isUnused(ServerLevel level) {
        return workshops.stream().allMatch(w -> w.isBlank() && !MachineMover.hasRecovery(level, this, w))
                && upgrades.stream().allMatch(ItemStack::isEmpty);
    }
}
