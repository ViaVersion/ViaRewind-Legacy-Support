package com.viaversion.viarewind.legacysupport.feature;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class BlockCollisionChangesTest {

    @Test
    public void identifiesLegacyChestCollisionShapes() {
        assertEquals("SINGLE", BlockCollisionChanges.identifyChestShape(new double[]{0.0625D, 0.0D, 0.0625D, 0.9375D, 0.875D, 0.9375D}));
        assertEquals("NORTH", BlockCollisionChanges.identifyChestShape(new double[]{0.0625D, 0.0D, 0.0D, 0.9375D, 0.875D, 0.9375D}));
        assertEquals("SOUTH", BlockCollisionChanges.identifyChestShape(new double[]{0.0625D, 0.0D, 0.0625D, 0.9375D, 0.875D, 1.0D}));
        assertEquals("WEST", BlockCollisionChanges.identifyChestShape(new double[]{0.0D, 0.0D, 0.0625D, 0.9375D, 0.875D, 0.9375D}));
        assertEquals("EAST", BlockCollisionChanges.identifyChestShape(new double[]{0.0625D, 0.0D, 0.0625D, 1.0D, 0.875D, 0.9375D}));
    }

    @Test
    public void rejectsUnknownOrMalformedChestCollisionShapes() {
        assertNull(BlockCollisionChanges.identifyChestShape(new double[]{0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D}));
        assertNull(BlockCollisionChanges.identifyChestShape(new double[]{0.0625D, 0.0D, 0.0625D, 0.9375D, 0.875D}));
        assertNull(BlockCollisionChanges.identifyChestShape(null));
    }
}