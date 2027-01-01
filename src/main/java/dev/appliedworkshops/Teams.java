package dev.appliedworkshops;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import java.util.UUID;
import net.minecraftforge.fml.ModList;

/** Who plays together. That is for FTB Teams to say, and without it nobody does. */
final class Teams {
    static final boolean LOADED = ModList.get().isLoaded("ftbteams");

    private Teams() {}

    /** Whether they are online does not matter. */
    static boolean together(UUID one, UUID other) { return LOADED && Ftb.together(one, other); }
    /** What somebody goes by who need not be here now. */
    static String name(UUID player) { return LOADED ? Ftb.name(player) : "?"; }

    private static final class Ftb {
        static boolean together(UUID one, UUID other) {
            var teams = FTBTeamsAPI.api();
            return teams.isManagerLoaded() && teams.getManager().arePlayersInSameTeam(one, other);
        }
        /** Everybody is a team by himself as well, and that has his name. */
        static String name(UUID player) { return FTBTeamsAPI.api().getManager().getPlayerTeamForPlayerID(player).map(team -> team.getName().getString()).orElse("?"); }
    }
}
