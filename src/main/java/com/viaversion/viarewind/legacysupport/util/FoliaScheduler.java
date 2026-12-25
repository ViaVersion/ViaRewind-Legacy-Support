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

package com.viaversion.viarewind.legacysupport.util;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

public final class FoliaScheduler {

    private static final boolean FOLIA = isFolia();

    private FoliaScheduler() {
    }

    public static void runGlobal(final Plugin plugin, final Runnable task) {
        if (FOLIA) {
            runGlobalTask(plugin, "run", new Class<?>[]{Plugin.class, Consumer.class}, plugin, (Consumer<Object>) ignored -> task.run());
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    public static void runGlobalLater(final Plugin plugin, final Runnable task, final long delay) {
        if (FOLIA) {
            runGlobalTask(plugin, "runDelayed", new Class<?>[]{Plugin.class, Consumer.class, long.class}, plugin, (Consumer<Object>) ignored -> task.run(), delay);
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, task, delay);
        }
    }

    public static void runGlobalTimer(final Plugin plugin, final Runnable task, final long initialDelay, final long period) {
        if (FOLIA) {
            runGlobalTask(plugin, "runAtFixedRate", new Class<?>[]{Plugin.class, Consumer.class, long.class, long.class}, plugin, (Consumer<Object>) ignored -> task.run(), initialDelay, period);
        } else {
            Bukkit.getScheduler().runTaskTimer(plugin, task, initialDelay, period);
        }
    }

    public static void runEntity(final Plugin plugin, final Entity entity, final Runnable task) {
        if (FOLIA) {
            runEntityTask(plugin, entity, "run", new Class<?>[]{Plugin.class, Consumer.class, Runnable.class}, plugin, (Consumer<Object>) ignored -> task.run(), null);
        } else if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    public static void runEntityLater(final Plugin plugin, final Entity entity, final Runnable task, final long delay) {
        if (FOLIA) {
            runEntityTask(plugin, entity, "runDelayed", new Class<?>[]{Plugin.class, Consumer.class, Runnable.class, long.class}, plugin, (Consumer<Object>) ignored -> task.run(), null, delay);
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, task, delay);
        }
    }

    public static void runEntityTimer(final Plugin plugin, final Entity entity, final Consumer<Object> task) {
        if (FOLIA) {
            runEntityTask(plugin, entity, "runAtFixedRate", new Class<?>[]{Plugin.class, Consumer.class, Runnable.class, long.class, long.class}, plugin, task, null, 1L, 1L);
        } else {
            final AtomicReference<Object> scheduledTask = new AtomicReference<>();
            final BukkitTask bukkitTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> task.accept(scheduledTask.get()), 1L, 1L);
            scheduledTask.set(bukkitTask);
        }
    }

    public static void cancel(final Object task) {
        if (task == null) {
            return;
        }
        if (task instanceof BukkitTask) {
            ((BukkitTask) task).cancel();
            return;
        }
        try {
            Class.forName("io.papermc.paper.threadedregions.scheduler.ScheduledTask").getMethod("cancel").invoke(task);
        } catch (ReflectiveOperationException e) {
            Bukkit.getLogger().log(Level.SEVERE, "Failed to cancel a scheduled task", e);
        }
    }

    private static void runGlobalTask(final Plugin plugin, final String methodName, final Class<?>[] parameterTypes, final Object... arguments) {
        try {
            final Object scheduler = Bukkit.class.getMethod("getGlobalRegionScheduler").invoke(null);
            final Class<?> schedulerClass = Class.forName("io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler");
            schedulerClass.getMethod(methodName, parameterTypes).invoke(scheduler, arguments);
        } catch (ReflectiveOperationException | LinkageError e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to schedule a Folia global task", e);
        }
    }

    private static void runEntityTask(final Plugin plugin, final Entity entity, final String methodName, final Class<?>[] parameterTypes, final Object... arguments) {
        try {
            final Object scheduler = Entity.class.getMethod("getScheduler").invoke(entity);
            final Class<?> schedulerClass = Class.forName("io.papermc.paper.threadedregions.scheduler.EntityScheduler");
            schedulerClass.getMethod(methodName, parameterTypes).invoke(scheduler, arguments);
        } catch (ReflectiveOperationException | LinkageError e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to schedule a Folia entity task", e);
        }
    }

    private static boolean isFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, FoliaScheduler.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}