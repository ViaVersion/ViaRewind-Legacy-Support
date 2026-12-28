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

import com.viaversion.viarewind.legacysupport.util.NMSUtil;
import com.viaversion.viarewind.legacysupport.util.ReflectionUtil;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;

import static com.viaversion.viarewind.legacysupport.util.NMSUtil.getNMSBlockClass;
import static com.viaversion.viarewind.legacysupport.util.ReflectionUtil.getFieldAccessible;

public class BlockCollisionChanges {

    public static void fixLilyPad(final Logger logger, final ProtocolVersion serverVersion) {
        try {
            final String BlockWaterLilyClassName = NMSUtil.NEWER_THAN_V26_1 ? "LilyPadBlock" : "BlockWaterLily";
            final String boundingBoxFieldName = NMSUtil.NEWER_THAN_V26_1 ? "SHAPE" : serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_20_3) ? "b" : "a";
            final Field boundingBoxField = getFieldAccessible(getNMSBlockClass(BlockWaterLilyClassName), boundingBoxFieldName);

            setBoundingBox(boundingBoxField.get(null), 0.0625, 0.0, 0.0625, 0.9375, 0.015625, 0.9375);
        } catch (Exception ex) {
            logger.log(Level.SEVERE, "Could not fix lily pad bounding box.", ex);
        }
    }

    public static void fixCarpet(final Logger logger, final ProtocolVersion serverVersion) {
        try {
            final String boundingBoxFieldName = NMSUtil.NEWER_THAN_V26_1 ? "SHAPE" : serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_20_3) ? "b" : "a";
            final String blockCarpetClassName = serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_17) ? "CarpetBlock" : "BlockCarpet";
            final Field boundingBoxField = getFieldAccessible(getNMSBlockClass(blockCarpetClassName), boundingBoxFieldName);

            setBoundingBox(boundingBoxField.get(0), 0.0D, -0.0000001D, 0.0D, 1.0D, 0.0000001D, 1.0D);
        } catch (Exception ex) {
            logger.log(Level.SEVERE, "Could not fix carpet bounding box.", ex);
        }
    }

    public static void fixGlassPanes(final Logger logger, final ProtocolVersion serverVersion) {
        fixConnectedThinBlockCollisions(logger, serverVersion, "glass pane", material -> material.name().endsWith("_PANE"));
    }

    public static void fixIronBars(final Logger logger, final ProtocolVersion serverVersion) {
        fixConnectedThinBlockCollisions(logger, serverVersion, "iron bars", material -> material == Material.IRON_BARS);
    }

    public static void fixChests(final Logger logger, final ProtocolVersion serverVersion) {
        try {
            final Class<?> chestBlockClass = getNMSBlockClass(serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_17) ? "ChestBlock" : "BlockChest");
            final Map<String, Object> chestShapes = new HashMap<>();

            for (Field field : chestBlockClass.getDeclaredFields()) {
                final String fieldType = field.getType().getSimpleName();
                if (!Modifier.isStatic(field.getModifiers())
                    || (!fieldType.contains("VoxelShape") && !fieldType.equals("AxisAlignedBB"))) {
                    continue;
                }

                field.setAccessible(true);
                final Object shape = field.get(null);
                if (shape == null) {
                    continue;
                }

                final String shapeType = identifyChestShape(getBoundingBoxValues(shape));
                if (shapeType != null && chestShapes.putIfAbsent(shapeType, shape) != null) {
                    throw new IllegalStateException("Found duplicate " + shapeType + " chest collision shapes");
                }
            }

            final String[] shapeTypes = {"SINGLE", "NORTH", "SOUTH", "WEST", "EAST"};
            if (chestShapes.size() != shapeTypes.length) {
                throw new IllegalStateException("Could not find all single and double chest collision shapes");
            }

            int updatedShapes = 0;
            for (String shapeType : shapeTypes) {
                final Object shape = chestShapes.get(shapeType);
                final double[] legacyBounds = getLegacyChestBounds(shapeType);
                if (!Arrays.equals(getBoundingBoxValues(shape), legacyBounds)) {
                    setBoundingBox(shape, legacyBounds);
                    if (!Arrays.equals(getBoundingBoxValues(shape), legacyBounds)) {
                        throw new IllegalStateException("Could not set legacy bounds for " + shapeType + " chest collision shape");
                    }
                    updatedShapes++;
                }
            }

            if (updatedShapes == 0) {
                logger.info("Verified legacy collision shapes for single and double chests.");
            } else {
                logger.info("Adjusted " + updatedShapes + " single and double chest collision shapes for legacy clients.");
            }
        } catch (Exception ex) {
            logger.log(Level.SEVERE, "Could not fix chest collision shapes.", ex);
        }
    }

    private static void fixConnectedThinBlockCollisions(final Logger logger, final ProtocolVersion serverVersion,
                                                        final String blockName, final Predicate<Material> materialFilter) {
        try {
            final Class<?> blockClass = getNMSBlockClass("Block");
            final Map<Object, BlockData> connectedBlocks = new IdentityHashMap<>();
            int matchingMaterials = 0;

            for (Material material : Material.values()) {
                if (!materialFilter.test(material)) {
                    continue;
                }
                matchingMaterials++;

                try {
                    final BlockData blockData = Bukkit.createBlockData(material);
                    final Object connectedBlock = getConnectedBlock(blockData, blockClass);
                    if (connectedBlock != null) {
                        connectedBlocks.putIfAbsent(connectedBlock, blockData);
                    }
                } catch (IllegalArgumentException ignored) {
                    // This material is not available on this server version.
                }
            }

            if (connectedBlocks.isEmpty()) {
                throw new IllegalStateException("Could not find NMS " + blockName + " blocks (checked " + matchingMaterials + " materials)");
            }

            for (Map.Entry<Object, BlockData> block : connectedBlocks.entrySet()) {
                if (!replaceConnectedBlockShapes(block.getKey(), block.getValue(), serverVersion, blockClass)) {
                    throw new IllegalStateException("Could not adjust " + blockName + " shapes for " + block.getKey().getClass().getName());
                }
            }
            logger.info("Adjusted " + blockName + " collision shapes for " + connectedBlocks.size() + " block types.");
        } catch (Exception ex) {
            logger.log(Level.SEVERE, "Could not fix " + blockName + " collision shapes.", ex);
        }
    }

    private static Object[] createLegacyConnectedBlockShapes(final Object connectedBlock, final BlockData blockData,
                                                             final ProtocolVersion serverVersion, final Class<?> blockClass) throws ReflectiveOperationException {
        final boolean newerThan1_17 = serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_17);
        final Class<?> voxelShapesClass = newerThan1_17
            ? Class.forName("net.minecraft.world.phys.shapes.Shapes")
            : getNMSBlockClass("VoxelShapes");
        Method boxMethod = ReflectionUtil.findMethod(voxelShapesClass, new String[]{"box", "a"}, double.class, double.class, double.class, double.class, double.class, double.class);
        if (boxMethod == null) {
            boxMethod = ReflectionUtil.findMethod(blockClass, new String[]{"box", "a"}, double.class, double.class, double.class, double.class, double.class, double.class);
        }
        if (boxMethod == null) {
            throw new IllegalStateException("Could not find a voxel shape box factory");
        }
        boxMethod.setAccessible(true);

        final Class<?> voxelShapeClass = boxMethod.getReturnType();
        final Method orMethod = ReflectionUtil.findMethod(voxelShapesClass, new String[]{"or", "a"}, voxelShapeClass, voxelShapeClass);
        if (orMethod == null) {
            throw new IllegalStateException("Could not find a voxel shape union method");
        }
        orMethod.setAccessible(true);

        final Method getState = ReflectionUtil.findMethod(blockData.getClass(), new String[]{"getState"});
        if (getState == null) {
            throw new IllegalStateException("Could not get the NMS state from connected block data");
        }
        getState.setAccessible(true);
        final Object defaultState = getState.invoke(blockData);
        final Method getAabbIndex = findConnectedBlockShapeIndexMethod(connectedBlock.getClass(), defaultState);
        final Object[] shapes = new Object[16];

        if (!(blockData instanceof MultipleFacing multipleFacing)) {
            throw new IllegalStateException("Connected block data does not expose connection faces");
        }
        final Set<BlockFace> allowedFaces = multipleFacing.getAllowedFaces();
        final BlockFace[] faces = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

        for (int mask = 0; mask < shapes.length; mask++) {
            final BlockData stateData = blockData.clone();
            if (!(stateData instanceof MultipleFacing connections)) {
                throw new IllegalStateException("Could not clone connected block data");
            }
            final boolean[] connected = new boolean[faces.length];
            for (int i = 0; i < faces.length; i++) {
                if (!allowedFaces.contains(faces[i])) {
                    throw new IllegalStateException("Missing connected block face " + faces[i]);
                }
                connected[i] = (mask & 1 << i) != 0;
                connections.setFace(faces[i], connected[i]);
            }

            final Object state = getState.invoke(stateData);
            final int index = ((Number) getAabbIndex.invoke(connectedBlock, state)).intValue();
            if (index < 0 || index >= shapes.length || shapes[index] != null) {
                throw new IllegalStateException("Invalid or duplicate connected block collision index " + index);
            }
            shapes[index] = createLegacyThinBlockShape(connected, boxMethod, orMethod);
        }

        for (Object shape : shapes) {
            if (shape == null) {
                throw new IllegalStateException("Could not create all connected thin block collision states");
            }
        }
        return shapes;
    }

    private static Method findConnectedBlockShapeIndexMethod(final Class<?> blockType, final Object state) {
        Method fallback = null;
        for (Class<?> currentType = blockType; currentType != null; currentType = currentType.getSuperclass()) {
            for (Method method : currentType.getDeclaredMethods()) {
                if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 1
                    || !method.getParameterTypes()[0].isInstance(state)
                    || (method.getReturnType() != int.class && method.getReturnType() != Integer.class)) {
                    continue;
                }
                if (method.getName().equals("getAABBIndex") || method.getName().equals("getBoundingBoxIndex") || method.getName().equals("a")) {
                    method.setAccessible(true);
                    return method;
                }
                if (fallback == null) {
                    fallback = method;
                }
            }
        }
        if (fallback != null) {
            fallback.setAccessible(true);
            return fallback;
        }
        throw new IllegalStateException("Could not find the connected thin block collision state index method");
    }

    private static Object createLegacyThinBlockShape(final boolean[] connected, final Method boxMethod,
                                                     final Method orMethod) throws ReflectiveOperationException {
        final boolean north = connected[0];
        final boolean east = connected[1];
        final boolean south = connected[2];
        final boolean west = connected[3];
        final boolean anyConnection = north || east || south || west;
        Object shape = null;

        if ((!west || !east) && anyConnection) {
            if (west) {
                shape = addThinBlockBox(shape, boxMethod, orMethod, 0.0D, 0.0D, 0.4375D, 0.5D, 1.0D, 0.5625D);
            } else if (east) {
                shape = addThinBlockBox(shape, boxMethod, orMethod, 0.5D, 0.0D, 0.4375D, 1.0D, 1.0D, 0.5625D);
            }
        } else {
            shape = addThinBlockBox(shape, boxMethod, orMethod, 0.0D, 0.0D, 0.4375D, 1.0D, 1.0D, 0.5625D);
        }

        if ((!north || !south) && anyConnection) {
            if (north) {
                shape = addThinBlockBox(shape, boxMethod, orMethod, 0.4375D, 0.0D, 0.0D, 0.5625D, 1.0D, 0.5D);
            } else if (south) {
                shape = addThinBlockBox(shape, boxMethod, orMethod, 0.4375D, 0.0D, 0.5D, 0.5625D, 1.0D, 1.0D);
            }
        } else {
            shape = addThinBlockBox(shape, boxMethod, orMethod, 0.4375D, 0.0D, 0.0D, 0.5625D, 1.0D, 1.0D);
        }

        return shape;
    }

    private static Object addThinBlockBox(final Object shape, final Method boxMethod, final Method orMethod,
                                          final double minX, final double minY, final double minZ,
                                          final double maxX, final double maxY, final double maxZ) throws ReflectiveOperationException {
        final Object box = boxMethod.invoke(null, minX, minY, minZ, maxX, maxY, maxZ);
        return shape == null ? box : orMethod.invoke(null, shape, box);
    }

    private static Object getConnectedBlock(final BlockData blockData, final Class<?> blockClass) throws ReflectiveOperationException {
        final Method getState = ReflectionUtil.findMethod(blockData.getClass(), new String[]{"getState"});
        if (getState != null) {
            getState.setAccessible(true);
            final Object state = getState.invoke(blockData);
            if (state != null) {
                final Object block = getBlockFromState(state, blockClass);
                if (block != null) {
                    return block;
                }
            }
        }

        for (Class<?> dataClass = blockData.getClass(); dataClass != null; dataClass = dataClass.getSuperclass()) {
            for (Field dataField : dataClass.getDeclaredFields()) {
                if (Modifier.isStatic(dataField.getModifiers())) {
                    continue;
                }
                dataField.setAccessible(true);
                final Object state = dataField.get(blockData);
                if (state == null) {
                    continue;
                }

                final Object block = getBlockFromState(state, blockClass);
                if (block != null) {
                    return block;
                }
            }
        }
        return null;
    }

    private static Object getBlockFromState(final Object state, final Class<?> blockClass) throws ReflectiveOperationException {
        final Method getBlock = ReflectionUtil.findMethod(state.getClass(), new String[]{"getBlock"});
        if (getBlock != null) {
            getBlock.setAccessible(true);
            final Object block = getBlock.invoke(state);
            if (blockClass.isInstance(block)) {
                return block;
            }
        }

        for (Class<?> stateClass = state.getClass(); stateClass != null; stateClass = stateClass.getSuperclass()) {
            for (Method stateMethod : stateClass.getDeclaredMethods()) {
                if (Modifier.isStatic(stateMethod.getModifiers()) || stateMethod.getParameterCount() != 0
                    || !blockClass.isAssignableFrom(stateMethod.getReturnType())) {
                    continue;
                }
                stateMethod.setAccessible(true);
                final Object block = stateMethod.invoke(state);
                if (blockClass.isInstance(block)) {
                    return block;
                }
            }
            for (Field stateField : stateClass.getDeclaredFields()) {
                if (Modifier.isStatic(stateField.getModifiers()) || !blockClass.isAssignableFrom(stateField.getType())) {
                    continue;
                }
                stateField.setAccessible(true);
                final Object block = stateField.get(state);
                if (blockClass.isInstance(block)) {
                    return block;
                }
            }
        }
        return null;
    }

    private static boolean replaceConnectedBlockShapes(final Object connectedBlock, final BlockData blockData,
                                                       final ProtocolVersion serverVersion, final Class<?> blockClass) throws ReflectiveOperationException {
        boolean updated = false;
        boolean collisionShapesUpdated = false;
        final Object[] legacyShapes = createLegacyConnectedBlockShapes(connectedBlock, blockData, serverVersion, blockClass);
        final Method getState = ReflectionUtil.findMethod(blockData.getClass(), new String[]{"getState"});
        getState.setAccessible(true);
        final Object defaultState = getState.invoke(blockData);
        final Method getAabbIndex = findConnectedBlockShapeIndexMethod(connectedBlock.getClass(), defaultState);

        for (Class<?> blockType = connectedBlock.getClass(); blockType != null; blockType = blockType.getSuperclass()) {
            for (Field field : blockType.getDeclaredFields()) {
                if (field.getType().isArray() && field.getType().getComponentType().getSimpleName().contains("VoxelShape")) {
                    final boolean collisionShapeField = field.getName().contains("collision");
                    if (serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_17) && !collisionShapeField) {
                        continue;
                    }
                    field.setAccessible(true);
                    final Object shapes = field.get(Modifier.isStatic(field.getModifiers()) ? null : connectedBlock);
                    if (shapes != null && Array.getLength(shapes) >= legacyShapes.length) {
                        for (int i = 0; i < legacyShapes.length; i++) {
                            Array.set(shapes, i, legacyShapes[i]);
                        }
                        updated = true;
                        collisionShapesUpdated |= collisionShapeField;
                    }
                } else if (serverVersion.newerThanOrEqualTo(ProtocolVersion.v26_1)
                    && field.getName().toLowerCase().contains("collision") && Function.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    final Object fieldOwner = Modifier.isStatic(field.getModifiers()) ? null : connectedBlock;
                    final Object value = field.get(fieldOwner);
                    if (value instanceof Function<?, ?>) {
                        final Function<Object, Object> replacement = state -> {
                            try {
                                final int index = ((Number) getAabbIndex.invoke(connectedBlock, state)).intValue();
                                if (index < 0 || index >= legacyShapes.length) {
                                    throw new IllegalStateException("Invalid connected block collision state index " + index);
                                }
                                return legacyShapes[index];
                            } catch (ReflectiveOperationException ex) {
                                throw new IllegalStateException("Could not read connected block state", ex);
                            }
                        };
                        field.set(fieldOwner, replacement);
                        updated = true;
                        collisionShapesUpdated = true;
                    }
                }
            }
        }
        return serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_17) ? collisionShapesUpdated : updated;
    }

    public static void fixLadder(final Logger logger, final ProtocolVersion serverVersion) {
        try {
            if (serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_20_5)) {
                final Class<?> blockLadderClass = getNMSBlockClass(NMSUtil.NEWER_THAN_V26_1 ? "LadderBlock" : "BlockLadder");

                final Map<String, double[]> overrides = new HashMap<>();
                overrides.put("EAST", new double[]{0.0D, 0.0D, 0.0D, 0.125D, 1.0D, 1.0D});
                overrides.put("WEST", new double[]{0.875D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D});
                overrides.put("SOUTH", new double[]{0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 0.125D});
                overrides.put("NORTH", new double[]{0.0D, 0.0D, 0.875D, 1.0D, 1.0D, 1.0D});

                Map<Object, Object> shapesMap = null;
                for (Field field : blockLadderClass.getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    if (!Map.class.isAssignableFrom(field.getType())) {
                        continue;
                    }
                    field.setAccessible(true);
                    final Object value = field.get(null);
                    if (value instanceof Map<?, ?>) {
                        @SuppressWarnings("unchecked") final Map<Object, Object> casted = (Map<Object, Object>) value;
                        shapesMap = casted;
                        break;
                    }
                }

                boolean updated = false;
                if (shapesMap != null) {
                    updated = updateShapesMap(shapesMap, overrides);
                }

                if (!updated) {
                    updated = updateShapeConstants(blockLadderClass, overrides);
                }

                if (!updated) {
                    throw new IllegalStateException("Could not adjust ladder shapes for modern versions");
                }
            } else {
                final boolean pre1_12_2 = serverVersion.olderThanOrEqualTo(ProtocolVersion.v1_12_2);
                final boolean pre1_13_2 = serverVersion.olderThanOrEqualTo(ProtocolVersion.v1_13_2);
                final boolean pre1_16_4 = serverVersion.olderThanOrEqualTo(ProtocolVersion.v1_16_4);
                final boolean pre1_20_2 = serverVersion.olderThanOrEqualTo(ProtocolVersion.v1_20_2);

                final Class<?> blockLadderClass = getNMSBlockClass("BlockLadder");

                final Field boundingBoxEastField = getFieldAccessible(blockLadderClass, pre1_12_2 ? "b" : pre1_13_2 ? "c" : pre1_16_4 ? "c" : pre1_20_2 ? "d" : "e");
                final Field boundingBoxWestField = getFieldAccessible(blockLadderClass, pre1_12_2 ? "c" : pre1_13_2 ? "o" : pre1_16_4 ? "d" : pre1_20_2 ? "e" : "f");
                final Field boundingBoxSouthField = getFieldAccessible(blockLadderClass, pre1_12_2 ? "d" : pre1_13_2 ? "p" : pre1_16_4 ? "e" : pre1_20_2 ? "f" : "g");
                final Field boundingBoxNorthField = getFieldAccessible(blockLadderClass, pre1_12_2 ? "e" : pre1_13_2 ? "q" : pre1_16_4 ? "f" : pre1_20_2 ? "g" : "h");

                setBoundingBox(boundingBoxEastField.get(null), 0.0D, 0.0D, 0.0D, 0.125D, 1.0D, 1.0D);
                setBoundingBox(boundingBoxWestField.get(null), 0.875D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D);
                setBoundingBox(boundingBoxSouthField.get(null), 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 0.125D);
                setBoundingBox(boundingBoxNorthField.get(null), 0.0D, 0.0D, 0.875D, 1.0D, 1.0D, 1.0D);
            }
        } catch (Exception ex) {
            logger.log(Level.SEVERE, "Could not fix ladder bounding box.", ex);
        }
    }

    static String identifyChestShape(final double[] bounds) {
        if (bounds == null || bounds.length != 6) {
            return null;
        }

        final double epsilon = 1.0E-3;
        final double minX = bounds[0];
        final double minZ = bounds[2];
        final double maxX = bounds[3];
        final double maxZ = bounds[5];
        final boolean centeredX = minX > epsilon && maxX < 1.0D - epsilon;
        final boolean centeredZ = minZ > epsilon && maxZ < 1.0D - epsilon;

        if (centeredX && centeredZ) {
            return "SINGLE";
        }
        if (centeredX && minZ <= epsilon && maxZ < 1.0D - epsilon) {
            return "NORTH";
        }
        if (centeredX && maxZ >= 1.0D - epsilon && minZ > epsilon) {
            return "SOUTH";
        }
        if (minX <= epsilon && centeredZ && maxX < 1.0D - epsilon) {
            return "WEST";
        }
        if (maxX >= 1.0D - epsilon && minX > epsilon && centeredZ) {
            return "EAST";
        }
        return null;
    }

    private static double[] getLegacyChestBounds(final String shapeType) {
        switch (shapeType) {
            case "SINGLE":
                return new double[]{0.0625D, 0.0D, 0.0625D, 0.9375D, 0.875D, 0.9375D};
            case "NORTH":
                return new double[]{0.0625D, 0.0D, 0.0D, 0.9375D, 0.875D, 0.9375D};
            case "SOUTH":
                return new double[]{0.0625D, 0.0D, 0.0625D, 0.9375D, 0.875D, 1.0D};
            case "WEST":
                return new double[]{0.0D, 0.0D, 0.0625D, 0.9375D, 0.875D, 0.9375D};
            case "EAST":
                return new double[]{0.0625D, 0.0D, 0.0625D, 1.0D, 0.875D, 0.9375D};
            default:
                throw new IllegalArgumentException("Unknown chest collision shape " + shapeType);
        }
    }

    private static void setBoundingBox(Object boundingBox, double... values) throws ReflectiveOperationException {
        switch (boundingBox.getClass().getSimpleName()) {
            case "AxisAlignedBB": // Legacy NMS
                setAxisAlignedBB(boundingBox, values);
                break;
            case "VoxelShapeArray": // Paper 1.20.4-
            case "ArrayVoxelShape": // Paper 1.20.5+
                setVoxelShapeArray(boundingBox, values);
                break;
            case "AABBVoxelShape": // Tuinity
                setAABBVoxelShape(boundingBox, values);
                break;
            default:
                throw new IllegalStateException("Unknown bounding box type: " + boundingBox.getClass().getName());
        }
    }

    private static void setAABBVoxelShape(Object boundingBox, double[] values) throws ReflectiveOperationException {
        for (Field field : boundingBox.getClass().getFields()) {
            // Set data for internally used AxisAlignedBB
            if (field.getType().getSimpleName().equals("AxisAlignedBB")) {
                setBoundingBox(field.get(boundingBox), values);
            }
            // Clear the cache
            if (field.getType().getSimpleName().equals("DoubleList")) {
                final Object doubleList = field.get(boundingBox);

                doubleList.getClass().getMethod("clear").invoke(doubleList);
            }
        }
    }

    private static void setAxisAlignedBB(final Object boundingBox, final double[] values) throws ReflectiveOperationException {
        final Field[] doubleFields = Arrays.stream(boundingBox.getClass().getDeclaredFields()).filter(f -> f.getType() == double.class && !Modifier.isStatic(f.getModifiers())).toArray(Field[]::new);

        if (doubleFields.length < 6) {
            throw new IllegalStateException("Invalid field count for " + boundingBox.getClass().getName() + ": " + doubleFields.length);
        }

        for (int i = 0; i < 6; i++) {
            Field currentField = doubleFields[i];
            currentField.setAccessible(true);
            currentField.setDouble(boundingBox, values[i]);
        }
    }

    private static void setVoxelShapeArray(final Object voxelShapeArray, final double[] values) throws ReflectiveOperationException {
        final Field[] doubleListFields = Arrays.stream(voxelShapeArray.getClass().getDeclaredFields()).filter(f -> f.getType().getSimpleName().equals("DoubleList")).toArray(Field[]::new);

        if (doubleListFields.length < 3) {
            throw new IllegalStateException("Invalid field count for " + voxelShapeArray.getClass().getName() + ": " + doubleListFields.length);
        }

        // FastUtil is relocated on Spigot but not on Paper
        final String doubleArrayListClass = doubleListFields[0].getType().getName().replace("DoubleList", "DoubleArrayList");
        final Method wrapMethod = Class.forName(doubleArrayListClass).getMethod("wrap", double[].class);

        for (int i = 0; i < 3; i++) {
            final double[] array = {values[i], values[i + 3]};

            final Field field = doubleListFields[i];
            field.setAccessible(true);
            field.set(voxelShapeArray, wrapMethod.invoke(null, (Object) array));
        }

        // Handle Paper voxel shape caching by clearing the cache
        final Class<?> voxelShape = voxelShapeArray.getClass().getSuperclass();

        final Field shape = getFieldAccessible(voxelShape, NMSUtil.NEWER_THAN_V26_1 ? "shape" : "a");
        final Field cachedShapeData = getFieldAccessible(shape.getType(), "cachedShapeData");
        if (cachedShapeData == null) { // No Paper or too old version
            return;
        }
        cachedShapeData.set(shape.get(voxelShapeArray), null);

        final Field isEmpty = getFieldAccessible(voxelShape, "isEmpty");
        isEmpty.setBoolean(voxelShapeArray, true);

        final Method initCache = ReflectionUtil.findMethod(voxelShape, new String[]{"initCache", "moonrise$initCache"});
        if (initCache == null) {
            throw new IllegalStateException("Could not find initCache method in " + voxelShape.getName());
        }
        initCache.invoke(voxelShapeArray);
    }

    private static boolean updateShapesMap(final Map<Object, Object> shapes, final Map<String, double[]> overrides) throws ReflectiveOperationException {
        if (shapes == null) {
            return false;
        }

        final Class<?> directionClass = Class.forName("net.minecraft.core.Direction");
        final Class<?> shapesClass = Class.forName("net.minecraft.world.phys.shapes.Shapes");
        final Class<?> blockClass = Class.forName("net.minecraft.world.level.block.Block");

        Method shapesBoxMethod = ReflectionUtil.findMethod(shapesClass, new String[]{"box", "a"}, double.class, double.class, double.class, double.class, double.class, double.class);
        if (shapesBoxMethod != null) {
            shapesBoxMethod.setAccessible(true);
        }

        Method blockBoxMethod = ReflectionUtil.findMethod(blockClass, new String[]{"box", "a"}, double.class, double.class, double.class, double.class, double.class, double.class);
        if (blockBoxMethod != null) {
            blockBoxMethod.setAccessible(true);
        }

        Method shapesCreateMethod = null;
        Constructor<?> aabbConstructor = null;
        if (shapesBoxMethod == null) {
            final Class<?> aabbClass = Class.forName("net.minecraft.world.phys.AABB");
            shapesCreateMethod = ReflectionUtil.findMethod(shapesClass, new String[]{"create", "a"}, aabbClass);
            if (shapesCreateMethod != null) {
                shapesCreateMethod.setAccessible(true);
                aabbConstructor = aabbClass.getDeclaredConstructor(double.class, double.class, double.class, double.class, double.class, double.class);
                aabbConstructor.setAccessible(true);
            }
        }

        final Method directionValueOf = directionClass.getMethod("valueOf", String.class);
        directionValueOf.setAccessible(true);

        boolean updated = false;
        try {
            for (Map.Entry<String, double[]> entry : overrides.entrySet()) {
                final Object direction = directionValueOf.invoke(null, entry.getKey());
                final Object voxelShape = createVoxelShape(shapesBoxMethod, blockBoxMethod, shapesCreateMethod, aabbConstructor, entry.getValue());
                shapes.put(direction, voxelShape);
                updated = true;
            }
        } catch (UnsupportedOperationException ex) {
            return false;
        }
        return updated;
    }

    private static boolean updateShapeConstants(final Class<?> blockLadderClass, final Map<String, double[]> overrides) throws ReflectiveOperationException {
        final Class<?> voxelShapeInterface = Class.forName("net.minecraft.world.phys.shapes.VoxelShape");

        boolean updated = false;
        for (Field field : blockLadderClass.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            final Object shapeObject = field.get(null);
            if (shapeObject == null) {
                continue;
            }
            if (!voxelShapeInterface.isAssignableFrom(shapeObject.getClass())
                && !shapeObject.getClass().getSimpleName().contains("VoxelShape")) {
                continue;
            }

            final double[] currentBounds = getBoundingBoxValues(shapeObject);
            if (currentBounds == null) {
                continue;
            }

            final String orientation = detectOrientation(currentBounds);
            if (orientation == null) {
                continue;
            }

            final double[] override = overrides.get(orientation);
            if (override == null) {
                continue;
            }

            setBoundingBox(shapeObject, override);
            updated = true;
        }
        return updated;
    }

    private static double[] getBoundingBoxValues(final Object boundingBox) throws ReflectiveOperationException {
        switch (boundingBox.getClass().getSimpleName()) {
            case "AxisAlignedBB":
                return getAxisAlignedBBValues(boundingBox);
            case "VoxelShapeArray":
            case "ArrayVoxelShape":
                return getVoxelShapeArrayValues(boundingBox);
            case "AABBVoxelShape":
                return getAABBVoxelShapeValues(boundingBox);
            default:
                return null;
        }
    }

    private static double[] getAABBVoxelShapeValues(final Object boundingBox) throws ReflectiveOperationException {
        for (Field field : boundingBox.getClass().getFields()) {
            if (field.getType().getSimpleName().equals("AxisAlignedBB")) {
                return getBoundingBoxValues(field.get(boundingBox));
            }
        }
        return null;
    }

    private static double[] getAxisAlignedBBValues(final Object boundingBox) throws ReflectiveOperationException {
        final Field[] doubleFields = Arrays.stream(boundingBox.getClass().getDeclaredFields()).filter(f -> f.getType() == double.class && !Modifier.isStatic(f.getModifiers())).toArray(Field[]::new);

        if (doubleFields.length < 6) {
            throw new IllegalStateException("Invalid field count for " + boundingBox.getClass().getName() + ": " + doubleFields.length);
        }

        final double[] values = new double[6];
        for (int i = 0; i < 6; i++) {
            final Field currentField = doubleFields[i];
            currentField.setAccessible(true);
            values[i] = currentField.getDouble(boundingBox);
        }
        return values;
    }

    private static double[] getVoxelShapeArrayValues(final Object voxelShapeArray) throws ReflectiveOperationException {
        final Field[] doubleListFields = Arrays.stream(voxelShapeArray.getClass().getDeclaredFields()).filter(f -> f.getType().getSimpleName().equals("DoubleList")).toArray(Field[]::new);

        if (doubleListFields.length < 3) {
            throw new IllegalStateException("Invalid field count for " + voxelShapeArray.getClass().getName() + ": " + doubleListFields.length);
        }

        final double[] values = new double[6];

        for (int i = 0; i < 3; i++) {
            final Field field = doubleListFields[i];
            field.setAccessible(true);
            final Object doubleList = field.get(voxelShapeArray);
            if (doubleList == null) {
                return null;
            }

            final Method getDouble = ReflectionUtil.findMethod(doubleList.getClass(), new String[]{"getDouble", "get"}, int.class);
            if (getDouble == null) {
                return null;
            }
            getDouble.setAccessible(true);

            values[i] = ((Number) getDouble.invoke(doubleList, 0)).doubleValue();
            values[i + 3] = ((Number) getDouble.invoke(doubleList, 1)).doubleValue();
        }

        return values;
    }

    private static String detectOrientation(final double[] bounds) {
        final double epsilon = 1.0E-3;
        final double minX = bounds[0];
        final double minZ = bounds[2];
        final double maxX = bounds[3];
        final double maxZ = bounds[5];

        if (minX <= epsilon && maxX <= 0.5D) {
            return "EAST";
        }
        if (maxX >= 1.0D - epsilon && minX >= 0.5D) {
            return "WEST";
        }
        if (minZ <= epsilon && maxZ <= 0.5D) {
            return "SOUTH";
        }
        if (maxZ >= 1.0D - epsilon && minZ >= 0.5D) {
            return "NORTH";
        }
        return null;
    }

    private static Object createVoxelShape(final Method shapesBoxMethod, final Method blockBoxMethod,
                                           final Method shapesCreateMethod, final Constructor<?> aabbConstructor,
                                           final double[] values) throws ReflectiveOperationException {
        if (shapesBoxMethod != null) {
            return shapesBoxMethod.invoke(null, values[0], values[1], values[2], values[3], values[4], values[5]);
        }
        if (shapesCreateMethod != null && aabbConstructor != null) {
            final Object aabb = aabbConstructor.newInstance(values[0], values[1], values[2], values[3], values[4], values[5]);
            return shapesCreateMethod.invoke(null, aabb);
        }
        if (blockBoxMethod != null) {
            final double scale = 16.0D;
            return blockBoxMethod.invoke(null,
                values[0] * scale, values[1] * scale, values[2] * scale,
                values[3] * scale, values[4] * scale, values[5] * scale);
        }
        throw new IllegalStateException("Unable to create voxel shape for ladder bounding box.");
    }
}
