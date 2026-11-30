/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.entity;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.entity.IntEntityProperty;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.AddPlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobArmorEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket;
import org.geysermc.geyser.GeyserBootstrap;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.properties.GeyserEntityProperties;
import org.geysermc.geyser.entity.properties.GeyserEntityPropertyManager;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.entity.type.player.PlayerEntity;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.EntityCache;
import org.geysermc.geyser.skin.SkinManager;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ObjectEntityMetadata;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.mockContextScoreboard;
import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.spawnPlayerSilently;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlayerVisibilityTest {

    @Test
    void restoresPropertiesWithTheLatestPendingValue() {
        Identifier identifier = mock(Identifier.class);
        when(identifier.toString()).thenReturn("test:visibility");
        IntProperty property = new IntProperty(identifier, 10, 0, 0);
        GeyserEntityProperties definitions = mock(GeyserEntityProperties.class);
        when(definitions.getProperties()).thenReturn(List.of(property));
        when(definitions.getPropertyIndex("test:visibility")).thenReturn(0);
        GeyserEntityPropertyManager manager = new GeyserEntityPropertyManager(definitions);
        manager.retain();
        manager.applyIntProperties(new ArrayList<>());
        manager.addProperty(property, 2);
        manager.applyIntProperties(new ArrayList<>());
        manager.addProperty(property, 3);
        manager.restore();
        List<IntEntityProperty> restored = new ArrayList<>();
        manager.applyIntProperties(restored);
        assertEquals(List.of(new IntEntityProperty(0, 3)), restored);
        assertFalse(manager.hasProperties());
    }

    @Test
    void filtersHiddenAddsWithoutChangingSharedPacketsOrDroppingRemovals() {
        EntityCache cache = new EntityCache(mock(GeyserSession.class));
        UUID hidden = UUID.randomUUID();
        cache.setPlayerVisible(hidden, false);
        PlayerListPacket packet = new PlayerListPacket();
        packet.setAction(PlayerListPacket.Action.ADD);
        packet.getEntries().add(new PlayerListPacket.Entry(hidden));
        PlayerListPacket.Entry visible = new PlayerListPacket.Entry(UUID.randomUUID());
        packet.getEntries().add(visible);
        PlayerListPacket.Entry removal = new PlayerListPacket.Entry(hidden);
        removal.setAction(PlayerListPacket.Action.REMOVE);
        packet.getEntries().add(removal);

        assertEquals(List.of(visible, removal), cache.filterPlayerList(packet).getEntries());
        assertEquals(3, packet.getEntries().size());
        assertFalse(new EntityCache(mock(GeyserSession.class)).isPlayerHidden(hidden));
        cache.setPlayerVisible(hidden, true);
        assertSame(packet, cache.filterPlayerList(packet));
    }

    @Test
    void hidesFutureSpawnsAndKeepsRulesWhenTheServerForgetsThePlayer() {
        mockContextScoreboard(context -> {
            EntityCache cache = context.session().getEntityCache();
            UUID uuid = UUID.randomUUID();
            cache.setPlayerVisible(uuid, false);
            EntitySpawnContext spawn = EntitySpawnContext.DUMMY_CONTEXT.apply(context.session(), uuid, VanillaEntities.PLAYER);
            PlayerEntity player = new PlayerEntity(spawn, "Hidden", null);
            cache.addPlayerEntity(player);
            cache.spawnEntity(player);
            assertTrue(player.isValid());
            assertTrue(drain(context).isEmpty());
            cache.removeEntity(player);
            cache.removePlayerEntity(uuid);
            drain(context);
            assertTrue(cache.isPlayerHidden(uuid));
            cache.setPlayerVisible(uuid, true);
            assertTrue(drain(context).isEmpty());
        });
    }

    @Test
    void restoresCurrentPositionMetadataFlagsEquipmentAndParrots() {
        mockContextScoreboard(context -> {
            PlayerEntity player = spawnPlayerSilently(context, "Target", 5);
            JavaRegistryProvider registries = mock(JavaRegistryProvider.class);
            when(context.session().javaRegistries()).thenReturn(registries);
            EntityCache cache = context.session().getEntityCache();
            player.setLeftParrot(new ObjectEntityMetadata<>(0, MetadataTypes.OPTIONAL_UNSIGNED_INT, OptionalInt.of(3)));
            player.getMetadata().put(EntityDataTypes.NAME, "Original");
            player.updateBedrockMetadata();
            drain(context);

            cache.setPlayerVisible(player.uuid(), false);
            List<BedrockPacket> hidden = drain(context);
            assertEquals(2, hidden.stream().filter(RemoveEntityPacket.class::isInstance).count());
            assertEquals(PlayerListPacket.Action.REMOVE, ((PlayerListPacket) hidden.getFirst()).getAction());
            assertTrue(player.isValid());
            cache.setPlayerVisible(player.uuid(), false);
            assertTrue(drain(context).isEmpty());

            player.setPosition(Vector3f.from(10, 70, 20));
            player.setFlag(EntityFlag.INVISIBLE, true); // Server invisibility must survive showing again.
            player.getMetadata().put(EntityDataTypes.NAME, "Updated");
            player.updateBedrockMetadata();
            player.spawnEntity();
            assertFalse(drain(context).stream().anyMatch(AddPlayerPacket.class::isInstance));
            player.getMetadata().put(EntityDataTypes.SCALE, 2f); // A pending update must win over the snapshot.

            GeyserBootstrap bootstrap = mock(GeyserBootstrap.class);
            when(context.mockOrSpy(GeyserImpl.class).getBootstrap()).thenReturn(bootstrap);
            when(bootstrap.getResourceOrThrow(anyString())).thenAnswer(invocation ->
                PlayerVisibilityTest.class.getClassLoader().getResourceAsStream(invocation.getArgument(0)));
            PlayerListPacket.Entry listEntry = new PlayerListPacket.Entry(player.uuid());
            try (var skins = mockStatic(SkinManager.class)) {
                skins.when(() -> SkinManager.buildEntryFromCachedSkin(context.session(), player))
                    .thenReturn(listEntry);
                cache.setPlayerVisible(player.uuid(), true);
            }
            List<BedrockPacket> shown = drain(context);
            AddPlayerPacket spawn = (AddPlayerPacket) shown.stream().filter(AddPlayerPacket.class::isInstance).findFirst().orElseThrow();
            assertEquals(player.position(), spawn.getPosition());
            assertEquals("Updated", spawn.getMetadata().get(EntityDataTypes.NAME));
            assertEquals(2f, spawn.getMetadata().get(EntityDataTypes.SCALE));
            assertEquals((byte) 1, spawn.getMetadata().get(EntityDataTypes.NAMETAG_ALWAYS_SHOW));
            assertTrue(spawn.getMetadata().getFlags().get(EntityFlag.INVISIBLE));
            assertTrue(shown.stream().anyMatch(MobArmorEquipmentPacket.class::isInstance));
            assertEquals(2, shown.stream().filter(MobEquipmentPacket.class::isInstance).count());
            AddEntityPacket parrotSpawn = (AddEntityPacket) shown.stream().filter(AddEntityPacket.class::isInstance).findFirst().orElseThrow();
            assertEquals(3, parrotSpawn.getMetadata().get(EntityDataTypes.VARIANT));
            cache.setPlayerVisible(player.uuid(), true);
            assertTrue(drain(context).isEmpty());
        });
    }

    @Test
    void suppressesParrotsAttachedWhileHiddenAndTheirDelayedLinks() {
        mockContextScoreboard(context -> {
            PlayerEntity player = spawnPlayerSilently(context, "Target", 5);
            EntityCache cache = context.session().getEntityCache();
            List<Runnable> scheduled = new ArrayList<>();
            doAnswer(invocation -> {
                scheduled.add(invocation.getArgument(0));
                return null;
            }).when(context.session()).scheduleInEventLoop(any(), anyLong(), any());

            cache.setPlayerVisible(player.uuid(), false);
            drain(context);
            player.setLeftParrot(new ObjectEntityMetadata<>(0, MetadataTypes.OPTIONAL_UNSIGNED_INT, OptionalInt.of(3)));
            assertFalse(drain(context).stream().anyMatch(AddEntityPacket.class::isInstance));
            scheduled.forEach(Runnable::run);
            assertTrue(drain(context).isEmpty());
        });
    }

    @Test
    void rejectsSelfAndDispatchesOtherRequestsToTheSessionEventLoop() {
        GeyserSession session = mock(GeyserSession.class);
        UUID self = UUID.randomUUID();
        when(session.javaUuid()).thenReturn(self);
        doCallRealMethod().when(session).setPlayerVisible(any(), anyBoolean());
        assertThrows(IllegalArgumentException.class, () -> session.setPlayerVisible(self, false));
        assertThrows(NullPointerException.class, () -> session.setPlayerVisible(null, false));
        verify(session, never()).ensureInEventLoop(any());
        session.setPlayerVisible(UUID.randomUUID(), false);
        verify(session).ensureInEventLoop(any());
    }

    private static List<BedrockPacket> drain(GeyserMockContext context) {
        List<BedrockPacket> packets = new ArrayList<>();
        BedrockPacket packet;
        while ((packet = context.nextPacket()) != null) {
            packets.add(packet);
        }
        return packets;
    }
}
