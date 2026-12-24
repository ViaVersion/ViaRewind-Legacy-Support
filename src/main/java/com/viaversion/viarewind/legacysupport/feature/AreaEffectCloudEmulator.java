/*
 * This file is part of ViaRewind-Legacy-Support - https://github.com/ViaVersion/ViaRewind-Legacy-Support
 * Copyright (C) 2018-2027 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.viaversion.viarewind.legacysupport.feature;

import com.viaversion.viarewind.legacysupport.BukkitPlugin;
import com.viaversion.viarewind.legacysupport.util.FoliaScheduler;
import com.viaversion.viarewind.legacysupport.util.NMSUtil;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.LingeringPotionSplashEvent;

@SuppressWarnings("unchecked")
public class AreaEffectCloudEmulator implements Listener {
    private final BukkitPlugin plugin;
    private volatile Player[] onlinePlayers = new Player[0];

    public AreaEffectCloudEmulator(final BukkitPlugin plugin) {
        this.plugin = plugin;
        FoliaScheduler.runGlobalTimer(plugin, () -> onlinePlayers = Bukkit.getOnlinePlayers().toArray(new Player[0]), 1L, 1L);
    }

    @EventHandler
    public void onEntitySpawn(LingeringPotionSplashEvent e) {
        final AreaEffectCloud cloud = e.getAreaEffectCloud();
        FoliaScheduler.runEntityTimer(plugin, cloud, scheduledTask -> {
            if (!cloud.isValid()) {
                FoliaScheduler.cancel(scheduledTask);
                return;
            }
            if (cloud.getParticle() != Particle.SPELL_MOB) {
                return;
            }

            final Location location = cloud.getLocation();
            final World world = location.getWorld();
            final double x = location.getX();
            final double y = location.getY();
            final double z = location.getZ();
            final float radius = cloud.getRadius();
            final int count = (int) Math.ceil(Math.PI * radius * radius);
            final double[] particleX = new double[count];
            final double[] particleZ = new double[count];
            for (int i = 0; i < count; i++) {
                final float angle = (float) Math.random() * 6.2831855F;
                final float distance = (float) Math.sqrt(Math.random()) * radius;
                particleX[i] = Math.cos(angle) * distance;
                particleZ[i] = Math.sin(angle) * distance;
            }

            final int color = cloud.getColor().asRGB();
            final int red = color >> 16 & 255;
            final int green = color >> 8 & 255;
            final int blue = color & 255;
            final Object data = NMSUtil.NEWER_THAN_V1_20_5 ? cloud.getColor() : null;
            final Particle particle = cloud.getParticle();

            for (Player player : onlinePlayers) {
                FoliaScheduler.runEntity(plugin, player, () -> {
                    if (!player.isOnline() || player.getWorld() != world || Via.getAPI().getPlayerProtocolVersion(player).newerThan(ProtocolVersion.v1_8)) {
                        return;
                    }
                    for (int i = 0; i < count; i++) {
                        player.spawnParticle(particle, x + particleX[i], y, z + particleZ[i], 0, red / 255f, green / 255f, blue / 255f, data);
                    }
                });
            }
        });
    }
}
