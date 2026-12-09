/*
 * WorldEdit, a Minecraft world manipulation toolkit
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldEdit team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldedit.forge;

import com.google.common.base.Optional;
import com.sk89q.worldedit.Vector;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.util.Direction;
import com.sk89q.worldedit.world.World;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

final class ForgeAdapter {

    private ForgeAdapter() {
    }

    public static World adapt(net.minecraft.world.World world) {
        return new ForgeWorld(world);
    }

    public static Vector adapt(Vec3d vector) {
        return new Vector(vector.x, vector.y, vector.z);
    }

    public static Vector adapt(BlockPos pos) {
        return new Vector(pos.getX(), pos.getY(), pos.getZ());
    }

    public static Vec3d toVec3(Vector vector) {
        return new Vec3d(vector.getBlockX(), vector.getBlockY(), vector.getBlockZ());
    }

    public static EnumFacing adapt(Direction face) {
        switch (face) {
            case NORTH: return EnumFacing.NORTH;
            case SOUTH: return EnumFacing.SOUTH;
            case WEST: return EnumFacing.WEST;
            case EAST: return EnumFacing.EAST;
            case DOWN: return EnumFacing.DOWN;
            case UP:
            default:
                return EnumFacing.UP;
        }
    }

    public static BlockPos toBlockPos(Vector vector) {
        return new BlockPos(vector.getBlockX(), vector.getBlockY(), vector.getBlockZ());
    }

    public static Map<String, String> getStateProperties(IBlockState state) {
        Map<String, String> properties = new LinkedHashMap<String, String>();
        for (IProperty<?> property : state.getPropertyKeys()) {
            properties.put(property.getName(), getPropertyValue(state, property));
        }
        return Collections.unmodifiableMap(properties);
    }

    public static Map<String, Set<String>> getStatePropertyValues(IBlockState state) {
        Map<String, Set<String>> properties = new LinkedHashMap<String, Set<String>>();
        for (IProperty<?> property : state.getPropertyKeys()) {
            Set<String> values = new LinkedHashSet<String>();
            for (Comparable<?> value : property.getAllowedValues()) {
                values.add(getPropertyName(property, value));
            }
            properties.put(property.getName(), Collections.unmodifiableSet(values));
        }
        return Collections.unmodifiableMap(properties);
    }

    public static IBlockState applyStateProperties(IBlockState state, Map<String, String> values)
            throws BlockStateException {
        for (Map.Entry<String, String> entry : values.entrySet()) {
            IProperty<?> property = null;
            for (IProperty<?> candidate : state.getPropertyKeys()) {
                if (candidate.getName().equals(entry.getKey())) {
                    property = candidate;
                    break;
                }
            }
            if (property == null) {
                throw new BlockStateException("Unknown block state property '" + entry.getKey() + "'");
            }
            state = applyProperty(state, property, entry.getKey(), entry.getValue());
        }
        return state;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String getPropertyValue(IBlockState state, IProperty<?> property) {
        IProperty<T> typedProperty = (IProperty<T>) property;
        return typedProperty.getName(state.getValue(typedProperty));
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String getPropertyName(IProperty<?> property, Comparable<?> value) {
        IProperty<T> typedProperty = (IProperty<T>) property;
        return typedProperty.getName((T) value);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> IBlockState applyProperty(
            IBlockState state, IProperty<?> property, String name, String value) throws BlockStateException {
        IProperty<T> typedProperty = (IProperty<T>) property;
        Optional<T> parsedValue = typedProperty.parseValue(value);
        if (!parsedValue.isPresent()) {
            throw new BlockStateException("Invalid value '" + value + "' for block state property '" + name + "'");
        }
        return state.withProperty(typedProperty, parsedValue.get());
    }

    public static class BlockStateException extends WorldEditException {
        private BlockStateException(String message) {
            super(message);
        }
    }

}
