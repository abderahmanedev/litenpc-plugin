package dev.litenpc;

import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import dev.litenpc.command.NpcCommand;
import dev.litenpc.listener.NpcInteractListener;
import dev.litenpc.manager.NpcManager;
import dev.litenpc.model.LiteNpc;
import dev.litenpc.model.NpcAnimation;
import dev.litenpc.model.NpcData;
import dev.litenpc.model.NpcPose;
import dev.litenpc.packet.AnimationIdResolver;
import dev.litenpc.packet.MetadataResolver;
import dev.litenpc.packet.PacketNpcService;
import dev.litenpc.spatial.SpatialChunkIndex;
import dev.litenpc.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LiteNpcTest {

    @Test
    void spatialChunkIndexKeyAndRelocate() {
        SpatialChunkIndex index = new SpatialChunkIndex();

        NpcData data = NpcData.builder("shop", "world", 100.5, 64.0, -45.2)
                .name("&aShopkeeper")
                .displayLines(List.of("&aShopkeeper", "<gray>Click to open"))
                .lookClose(true)
                .build();

        LiteNpc npc = new LiteNpc(data);
        index.add(npc);

        // chunkX = floor(100.5) >> 4 = 6, chunkZ = floor(-45.2) >> 4 = -3
        assertEquals(6, data.chunkX());
        assertEquals(-3, data.chunkZ());
        assertEquals(1, index.getChunkNpcs("world", 6, -3).size());
        assertEquals(0, index.getChunkNpcs("world_nether", 6, -3).size());

        long oldKey = npc.chunkKey();
        NpcData moved = data.toBuilder().location("world", -300.0, 70.0, 512.0, 0f, 0f).build();
        npc.updateData(moved);
        index.relocate(npc, oldKey, npc.chunkKey());

        assertEquals(0, index.getChunkNpcs("world", 6, -3).size());
        assertEquals(1, index.getChunkNpcs("world", -19, 32).size());
    }

    @Test
    void spatialKeySupportsNegativeChunkCoordinatesWithoutCollision() {
        long k1 = SpatialChunkIndex.key("world", -1, -1);
        long k2 = SpatialChunkIndex.key("world", -1, 0);
        long k3 = SpatialChunkIndex.key("world", 0, -1);
        long k4 = SpatialChunkIndex.key("world_nether", -1, -1);

        assertNotEquals(k1, k2);
        assertNotEquals(k1, k3);
        assertNotEquals(k1, k4);
    }

    @Test
    void textUtilParsesMiniMessageAndLegacyCodes() {
        Component legacy = TextUtil.parse("&aHello &lWorld");
        assertEquals("Hello World", PlainTextComponentSerializer.plainText().serialize(legacy));

        Component mm = TextUtil.parse("<gold><bold>Merchant</bold></gold>");
        assertEquals("Merchant", PlainTextComponentSerializer.plainText().serialize(mm));

        Component multi = TextUtil.joinLines(List.of("&eLine 1", "<aqua>Line 2"));
        assertEquals("Line 1\nLine 2", PlainTextComponentSerializer.plainText().serialize(multi));
    }

    @Test
    void npcDataIsImmutableAndSafe() {
        NpcData base = NpcData.builder("guard", "world", 0, 64, 0)
                .displayLines(List.of("Guard"))
                .clickActions(List.of("message:&aHello %player%"))
                .build();

        assertThrows(UnsupportedOperationException.class, () -> base.displayLines().add("extra"));
        assertThrows(UnsupportedOperationException.class, () -> base.clickActions().add("console:say hi"));
        assertEquals(8.0, base.lookDistance());
        assertEquals(1.0, base.scale());
    }

    @Test
    void metadataResolverSelectsCorrectVersionFallbacks() {
        assertTrue(MetadataResolver.isAvatarLayoutVersion("26.3"));
        assertTrue(MetadataResolver.isAvatarLayoutVersion("26.1-rc1"));
        assertTrue(MetadataResolver.isAvatarLayoutVersion("1.21.9"));
        assertTrue(MetadataResolver.isAvatarLayoutVersion("1.21.11"));
        assertFalse(MetadataResolver.isAvatarLayoutVersion("1.21.8"));
        assertFalse(MetadataResolver.isAvatarLayoutVersion("1.21.4"));

        MetadataResolver modern = MetadataResolver.resolve(null, "26.3");
        assertEquals(0, modern.sharedFlagsIndex());
        assertEquals(6, modern.poseIndex());
        assertEquals(16, modern.skinLayersIndex());
        assertEquals(11, modern.displayTranslationIndex());
        assertEquals(12, modern.displayScaleIndex());
        assertEquals(15, modern.displayBillboardIndex());
        assertEquals(17, modern.displayViewRangeIndex());
        assertEquals(23, modern.textDisplayTextIndex());
        assertEquals(24, modern.textDisplayLineWidthIndex());
        assertEquals(25, modern.textDisplayBackgroundColorIndex());
        assertEquals(27, modern.textDisplayStyleFlagsIndex());

        MetadataResolver legacy = MetadataResolver.resolve(null, "1.21.4");
        assertEquals(17, legacy.skinLayersIndex());
    }

    @Test
    void posesAnimationsAndDynamicHologramHeights() {
        assertEquals(NpcPose.SITTING, NpcPose.fromString("sitting"));
        assertEquals(EntityPose.STANDING, NpcPose.SITTING.toPacketPose());
        assertEquals(EntityPose.FALL_FLYING, NpcPose.GLIDING.toPacketPose());
        assertEquals((byte) 0x02, NpcPose.CROUCHING.sharedFlagBit());
        assertEquals((byte) 0x10, NpcPose.SWIMMING.sharedFlagBit());
        assertEquals((byte) 0x80, NpcPose.GLIDING.sharedFlagBit());

        assertEquals(NpcAnimation.SWING_MAIN_HAND, NpcAnimation.fromString("swing"));
        assertEquals(NpcAnimation.SWING_OFF_HAND, NpcAnimation.fromString("swing_offhand"));
        assertEquals(NpcAnimation.MAGIC_CRIT, NpcAnimation.fromString("magic_crit"));
        assertEquals(NpcAnimation.NONE, NpcAnimation.fromString("none"));

        NpcData standing = NpcData.builder("bench", "world", 0, 64, 0)
                .loopIntervalTicks(2) // clamped to MIN_LOOP_INTERVAL_TICKS (10)
                .build();
        assertEquals(NpcPose.STANDING, standing.pose());
        assertEquals(-0.55, standing.seatYOffset(), 1e-6);
        assertEquals(NpcAnimation.NONE, standing.loopAnimation());
        assertEquals(10, standing.loopIntervalTicks());
        assertTrue(standing.animateOnClick());

        double standingY = PacketNpcService.hologramY(standing);
        double sittingY = PacketNpcService.hologramY(standing.toBuilder().pose(NpcPose.SITTING).build());
        double crouchingY = PacketNpcService.hologramY(standing.toBuilder().pose(NpcPose.CROUCHING).build());
        double sleepingY = PacketNpcService.hologramY(standing.toBuilder().pose(NpcPose.SLEEPING).build());

        assertEquals(standingY - 0.55, sittingY, 1e-6);
        assertEquals(standingY - 0.35, crouchingY, 1e-6);
        assertEquals(standingY - 1.10, sleepingY, 1e-6);
    }

    @Test
    void slugGenerationColorStrippingAndQuotedTokenizer() {
        assertEquals("Abdou DZ", TextUtil.stripColors("&6&lAbdou DZ"));
        assertEquals("Abdou DZ", TextUtil.stripColors("<gold><bold>Abdou DZ</bold></gold>"));
        assertEquals("مرحبا", TextUtil.stripColors("&aمرحبا"));

        Set<String> existing = new HashSet<>();
        String first = NpcManager.generateUniqueId("abdou dz", existing::contains);
        assertEquals("abdou_dz", first);
        existing.add(first);

        String second = NpcManager.generateUniqueId("&6&lAbdou DZ", existing::contains);
        assertEquals("abdou_dz_2", second);
        existing.add(second);

        String arabic1 = NpcManager.generateUniqueId("مرحبا", existing::contains);
        assertEquals("npc_1", arabic1);
        existing.add(arabic1);

        String arabic2 = NpcManager.generateUniqueId("★", existing::contains);
        assertEquals("npc_2", arabic2);

        List<NpcCommand.Token> tokens = NpcCommand.tokenizeArgs(
                new String[]{"pose", "\"abdou", "dz\"", "sitting"}
        );
        assertEquals(3, tokens.size());
        assertEquals("pose", tokens.get(0).value());
        assertEquals("abdou dz", tokens.get(1).value());
        assertEquals(3, tokens.get(1).nextRawIndex());
        assertEquals("sitting", tokens.get(2).value());

        List<NpcCommand.Token> renameTokens = NpcCommand.tokenizeArgs(
                new String[]{"rename", "\"abdou", "dz\"", "&6New", "Name"}
        );
        assertEquals("abdou dz", renameTokens.get(1).value());
        assertEquals(3, renameTokens.get(1).nextRawIndex());

        LiteNpc npc = new LiteNpc(NpcData.builder(first, "world", 0, 64, 0).name("abdou dz").build());
        assertTrue(npc.profileName().length() <= 16);
        assertFalse(npc.profileName().contains(" "));
    }

    @Test
    void versionSafeAnimationsOnV26_3AndLegacy() {
        AnimationIdResolver modern = AnimationIdResolver.resolve(null, "26.3");
        assertTrue(modern.swingUsesDedicatedPacket());
        assertEquals(1, modern.criticalHitId());
        assertEquals(2, modern.magicCriticalHitId());
        assertEquals(0, modern.wakeUpId());

        PacketNpcService.AnimationRoute swingMain26 = PacketNpcService.selectAnimationRoute(
                NpcAnimation.SWING_MAIN_HAND, modern, ServerVersion.V_26_3, ClientVersion.V_26_3
        );
        assertEquals(PacketNpcService.AnimationRouteKind.SWING_MAIN_DEDICATED, swingMain26.kind());

        PacketNpcService.AnimationRoute swingOff26 = PacketNpcService.selectAnimationRoute(
                NpcAnimation.SWING_OFF_HAND, modern, ServerVersion.V_26_3, ClientVersion.V_26_3
        );
        assertEquals(PacketNpcService.AnimationRouteKind.SWING_OFF_DEDICATED, swingOff26.kind());

        PacketNpcService.AnimationRoute crit26 = PacketNpcService.selectAnimationRoute(
                NpcAnimation.CRIT, modern, ServerVersion.V_26_3, ClientVersion.V_26_3
        );
        assertEquals(PacketNpcService.AnimationRouteKind.WRAPPER_ENTITY_ANIMATION, crit26.kind());
        assertEquals(1, crit26.peType().getId(ServerVersion.V_26_3));

        PacketNpcService.AnimationRoute hurt26 = PacketNpcService.selectAnimationRoute(
                NpcAnimation.HURT, modern, ServerVersion.V_26_3, ClientVersion.V_26_3
        );
        assertEquals(PacketNpcService.AnimationRouteKind.HURT, hurt26.kind());

        AnimationIdResolver legacy = AnimationIdResolver.resolve(null, "1.21.4");
        assertFalse(legacy.swingUsesDedicatedPacket());
        assertEquals(0, legacy.swingMainHandId());
        assertEquals(3, legacy.swingOffHandId());
        assertEquals(4, legacy.criticalHitId());

        PacketNpcService.AnimationRoute swingLegacy = PacketNpcService.selectAnimationRoute(
                NpcAnimation.SWING_MAIN_HAND, legacy, ServerVersion.V_1_21_4, ClientVersion.V_1_21_4
        );
        assertEquals(PacketNpcService.AnimationRouteKind.WRAPPER_ENTITY_ANIMATION, swingLegacy.kind());
        assertEquals(
                WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM,
                swingLegacy.peType()
        );
        assertEquals(0, swingLegacy.peType().getId(ServerVersion.V_1_21_4));
    }

    @Test
    void customCommandPlaceholdersAndNormalization() {
        assertEquals(
                "give Abdou diamond 1 Abdou Abdou",
                NpcInteractListener.applyPlayerPlaceholders("Abdou", "give %player% diamond 1 {player} %player_name%")
        );
        assertEquals("dm open shop", NpcInteractListener.normalizeCommand("  //dm open shop  "));
        assertEquals("warp lobby", NpcInteractListener.normalizeCommand("/warp lobby"));

        assertEquals("dm open shop", NpcCommand.normalizeActionValue("player", "\"/dm open shop\""));
        assertEquals("say hi %player%", NpcCommand.normalizeActionValue("console", "  /say hi %player% "));
        assertEquals("skyblock", NpcCommand.normalizeActionValue("server", " \"skyblock\" "));
        assertEquals("\"&aHello!\"", NpcCommand.normalizeActionValue("message", " \"&aHello!\" "));
    }
}
