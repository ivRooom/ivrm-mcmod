package jp.ivrm.playerbridge.exchange;

import harmonised.pmmo.api.APIUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import net.puffish.skillsmod.api.Category;
import net.puffish.skillsmod.api.SkillsAPI;

import java.util.UUID;

/**
 * Production {@link ExchangeGateway} (ivrm-web #2563 S2):
 * Puffish SkillsAPI for the balance and PMMO APIUtils for
 * the grant. The signatures used here were verified against
 * the production jars by bytecode inspection
 * (puffish_skills-0.17.3-26.1-neoforge.jar,
 * pmmo-26.1.2-2.8.36.jar).
 *
 * <p>Deductions and refunds are booked under a dedicated
 * Puffish point source ({@code ivrm_player_bridge:puffish_pmmo_exchange})
 * so exchange movements stay distinguishable from earned
 * points in the per-source breakdown. The balance check is
 * {@link Category#getPointsLeft} (total - spent), never the
 * cumulative total: points already spent on skill unlocks
 * must not be convertible a second time.</p>
 *
 * <p>This class references Puffish / PMMO types directly,
 * so it may only be touched when both mods are loaded
 * (see IvrmPlayerBridge#initializeExchange).</p>
 */
public final class PuffishPmmoGateway implements ExchangeGateway {

    static final Identifier EXCHANGE_POINT_SOURCE =
            Identifier.parse("ivrm_player_bridge:puffish_pmmo_exchange");

    @Override
    public PlayerLookup lookupPlayer(UUID playerUuid, String playerName) {
        ServerPlayer byUuid = null;
        boolean nameTakenByOther = false;
        for (ServerPlayer player : ServerLifecycleHooks.getCurrentServer().getPlayerList().getPlayers()) {
            if (player.getUUID().equals(playerUuid)) {
                byUuid = player;
            } else if (player.getGameProfile().name().equals(playerName)) {
                nameTakenByOther = true;
            }
        }
        if (byUuid == null) {
            return nameTakenByOther ? PlayerLookup.IDENTITY_MISMATCH : PlayerLookup.OFFLINE;
        }
        return byUuid.getGameProfile().name().equals(playerName)
                ? PlayerLookup.ONLINE
                : PlayerLookup.IDENTITY_MISMATCH;
    }

    @Override
    public int pointsLeft(UUID playerUuid, String sourceCategory) {
        return category(sourceCategory).getPointsLeft(requirePlayer(playerUuid));
    }

    @Override
    public void deductPoints(UUID playerUuid, String sourceCategory, int points) {
        ServerPlayer player = requirePlayer(playerUuid);
        Category category = category(sourceCategory);
        if (category.getPointsLeft(player) < points) {
            throw new IllegalStateException("puffish balance changed before deduction");
        }
        category.addPoints(player, EXCHANGE_POINT_SOURCE, -points);
    }

    @Override
    public void restorePoints(UUID playerUuid, String sourceCategory, int points) {
        category(sourceCategory).addPoints(requirePlayer(playerUuid), EXCHANGE_POINT_SOURCE, points);
    }

    @Override
    public long pmmoXp(UUID playerUuid, String destinationSkill) {
        return APIUtils.getXp(destinationSkill, requirePlayer(playerUuid));
    }

    @Override
    public void grantPmmoXp(UUID playerUuid, String destinationSkill, long xpAmount) {
        APIUtils.addXp(destinationSkill, requirePlayer(playerUuid), xpAmount);
    }

    private Category category(String sourceCategory) {
        return SkillsAPI.getCategory(Identifier.parse("puffish_skills:" + sourceCategory))
                .orElseThrow(() -> new IllegalStateException("puffish category not found: " + sourceCategory));
    }

    private ServerPlayer requirePlayer(UUID playerUuid) {
        ServerPlayer player =
                ServerLifecycleHooks.getCurrentServer().getPlayerList().getPlayer(playerUuid);
        if (player == null) {
            throw new IllegalStateException("player went offline during exchange");
        }
        return player;
    }
}
