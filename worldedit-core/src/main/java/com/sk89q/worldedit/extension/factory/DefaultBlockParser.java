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

package com.sk89q.worldedit.extension.factory;

import com.sk89q.worldedit.*;
import com.sk89q.worldedit.blocks.*;
import com.sk89q.worldedit.blocks.metadata.MobType;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.extension.input.DisallowedUsageException;
import com.sk89q.worldedit.extension.input.InputParseException;
import com.sk89q.worldedit.extension.input.NoMatchException;
import com.sk89q.worldedit.extension.input.ParserContext;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.internal.registry.InputParser;
import com.sk89q.worldedit.world.World;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Parses block input strings.
 */
class DefaultBlockParser extends InputParser<BaseBlock> {

    protected DefaultBlockParser(WorldEdit worldEdit) {
        super(worldEdit);
    }

    private static BaseBlock getBlockInHand(Actor actor) throws InputParseException {
        if (actor instanceof Player) {
            try {
                return ((Player) actor).getBlockInHand();
            } catch (NotABlockException e) {
                throw new InputParseException("You're not holding a block!");
            } catch (WorldEditException e) {
                throw new InputParseException("Unknown error occurred: " + e.getMessage(), e);
            }
        } else {
            throw new InputParseException("The user is not a player!");
        }
    }

    @Override
    public BaseBlock parseFromInput(String input, ParserContext context)
            throws InputParseException {
        Map<String, String> stateProperties = parseStateProperties(input);
        String originalInput = removeStateProperties(input);
        String normalizedInput = originalInput.replace("_", " ").replace(";", "|");
        BaseBlock block;
        Exception suppressed = null;
        try {
            block = parseLogic(normalizedInput, context);
            if (block == null) {
                return null;
            }
        } catch (Exception e) {
            suppressed = e;
            try {
                block = parseLogic(originalInput, context);
            } catch (Exception fallback) {
                if (suppressed != null) {
                    fallback.addSuppressed(suppressed);
                }
                throw fallback;
            }
        }

        if (!stateProperties.isEmpty() || block.getStateProperties().isEmpty()) {
            applyStateProperties(block, stateProperties, context,
                    hasExplicitMetadata(originalInput, block.getData()));
        }
        return block;
    }

    private static boolean hasExplicitMetadata(String input, int data) {
        int wildcardSeparator = input.indexOf('|');
        String blockInput = wildcardSeparator >= 0 ? input.substring(0, wildcardSeparator) : input;
        int metadataSeparator = blockInput.lastIndexOf(':');
        if (metadataSeparator < 0) {
            return false;
        }
        try {
            return Integer.parseInt(blockInput.substring(metadataSeparator + 1)) == data;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static Map<String, String> parseStateProperties(String input) throws InputParseException {
        int open = input.indexOf('[');
        int close = input.indexOf(']');
        if (open < 0) {
            if (close >= 0) {
                throw new NoMatchException("Invalid block state syntax: missing '['");
            }
            return new LinkedHashMap<String, String>();
        }
        if (close != input.length() - 1 || close < open || input.indexOf('[', open + 1) >= 0) {
            throw new NoMatchException("Invalid block state syntax: expected one trailing '[property=value,...]' list");
        }

        String propertyList = input.substring(open + 1, close).trim();
        if (propertyList.isEmpty()) {
            throw new NoMatchException("Block state property list cannot be empty");
        }

        Map<String, String> properties = new LinkedHashMap<String, String>();
        for (String property : propertyList.split(",", -1)) {
            String entry = property.trim();
            int equals = entry.indexOf('=');
            if (equals <= 0 || equals != entry.lastIndexOf('=') || equals == entry.length() - 1) {
                throw new NoMatchException("Invalid block state property '" + entry + "'; expected name=value");
            }
            String name = entry.substring(0, equals).trim();
            String value = entry.substring(equals + 1).trim();
            if (name.isEmpty() || value.isEmpty()) {
                throw new NoMatchException("Invalid block state property '" + entry + "'; expected name=value");
            }
            if (properties.put(name, value) != null) {
                throw new NoMatchException("Duplicate block state property '" + name + "'");
            }
        }
        return properties;
    }

    private static String removeStateProperties(String input) {
        int open = input.indexOf('[');
        return open < 0 ? input : input.substring(0, open);
    }

    private static void applyStateProperties(BaseBlock block, Map<String, String> requested, ParserContext context,
                                             boolean hasExplicitMetadata)
            throws InputParseException {
        World world = context.getWorld();
        Map<String, String> properties = requested;
        if (world != null) {
            Map<String, Set<String>> validValues = world.getBlockStatePropertyValues(block.getId());
            if (validValues != null) {
                for (Map.Entry<String, String> entry : requested.entrySet()) {
                    Set<String> values = validValues.get(entry.getKey());
                    if (values == null) {
                        throw new NoMatchException("Unknown state property '" + entry.getKey()
                                + "' for block " + block.getId());
                    }
                    if (!values.contains(entry.getValue())) {
                        throw new NoMatchException("Invalid value '" + entry.getValue() + "' for state property '"
                                + entry.getKey() + "' on block " + block.getId());
                    }
                }
            }
            if (!context.isPreferringWildcard()) {
                Map<String, String> baseProperties = world.getBlockStateProperties(block.getId(), block.getData());
                if (baseProperties != null) {
                    properties = new LinkedHashMap<String, String>(baseProperties);
                    properties.putAll(requested);
                    if (hasExplicitMetadata) {
                        for (Map.Entry<String, String> entry : requested.entrySet()) {
                            if (isMetadataProperty(world, block.getId(), entry.getKey())) {
                                String metadataValue = baseProperties.get(entry.getKey());
                                if (metadataValue != null) {
                                    properties.put(entry.getKey(), metadataValue);
                                }
                            }
                        }
                    }
                }
            }
        }
        block.setStateProperties(properties);
    }

    private static boolean isMetadataProperty(World world, int blockId, String propertyName) {
        // A property is controlled by legacy metadata only if its value changes across data values.
        String firstValue = null;
        boolean foundValue = false;
        for (int data = 0; data <= BaseBlock.MAX_DATA; data++) {
            Map<String, String> properties = world.getBlockStateProperties(blockId, data);
            String value = properties != null ? properties.get(propertyName) : null;
            if (value == null) {
                continue;
            }
            if (!foundValue) {
                firstValue = value;
                foundValue = true;
            } else if (!firstValue.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private BaseBlock parseLogic(String input, ParserContext context)
            throws InputParseException, NoMatchException,
            DisallowedUsageException {
        BlockType blockType;
        String[] blockAndExtraData = input.split("\\|");
        String[] blockLocator = blockAndExtraData[0].split(":", 3);
        String[] typeAndData;
        switch (blockLocator.length) {
            case 3:
                typeAndData = new String[] {
                        blockLocator[0] + ":" + blockLocator[1],
                        blockLocator[2] };
                break;
            default:
                typeAndData = blockLocator;
        }
        String testId = typeAndData[0];

        int blockId = -1;

        int data = -1;

        boolean parseDataValue = true;

        if ("hand".equalsIgnoreCase(testId)) {
            // Get the block type from the item in the user's hand.
            final BaseBlock blockInHand = getBlockInHand(context.requireActor());
            if (blockInHand.getClass() != BaseBlock.class) {
                return blockInHand;
            }

            blockId = blockInHand.getId();
            blockType = BlockType.fromID(blockId);
            data = blockInHand.getData();
        } else if ("pos1".equalsIgnoreCase(testId)) {
            // Get the block type from the "primary position"
            final World world = context.requireWorld();
            final BlockVector primaryPosition;
            try {
                primaryPosition = context.requireSession().getRegionSelector(world).getPrimaryPosition();
            } catch (IncompleteRegionException e) {
                throw new InputParseException("Your selection is not complete.");
            }
            final BaseBlock blockInHand = world.getBlock(primaryPosition);
            if (blockInHand.getClass() != BaseBlock.class) {
                return blockInHand;
            }

            blockId = blockInHand.getId();
            blockType = BlockType.fromID(blockId);
            data = blockInHand.getData();
        } else {
            // Attempt to parse the item ID or otherwise resolve an item/block
            // name to its numeric ID
            try {
                blockId = Integer.parseInt(testId);
                blockType = BlockType.fromID(blockId);
            } catch (NumberFormatException e) {
                blockType = BlockType.lookup(testId);
                if (blockType == null) {
                    int t = worldEdit.getServer().resolveItem(testId);
                    if (t >= 0) {
                        blockType = BlockType.fromID(t); // Could be null
                        blockId = t;
                    } else if (blockLocator.length == 2) { // Block IDs in MC 1.7 and above use mod:name
                        t = worldEdit.getServer().resolveItem(blockAndExtraData[0]);
                        if (t >= 0) {
                            blockType = BlockType.fromID(t); // Could be null
                            blockId = t;
                            typeAndData = new String[] { blockAndExtraData[0] };
                            testId = blockAndExtraData[0];
                        }
                    }
                }
            }

            if (blockId == -1 && blockType == null) {
                // Maybe it's a cloth
                ClothColor col = ClothColor.lookup(testId);
                if (col == null) {
                    throw new NoMatchException("Can't figure out what block '" + input + "' refers to");
                }

                blockType = BlockType.CLOTH;
                data = col.getID();

                // Prevent overriding the data value
                parseDataValue = false;
            }

            // Read block ID
            if (blockId == -1) {
                blockId = blockType.getID();
            }

            if (!context.requireWorld().isValidBlockType(blockId)) {
                throw new NoMatchException("Does not match a valid block type: '" + input + "'");
            }
        }

        if (!context.isPreferringWildcard() && data == -1) {
            // No wildcards allowed => eliminate them.
            data = 0;
        }

        if (parseDataValue) { // Block data not yet detected
            // Parse the block data (optional)
            try {
                if (typeAndData.length > 1 && !typeAndData[1].isEmpty()) {
                    data = Integer.parseInt(typeAndData[1]);
                }

                if (data > 15) {
                    throw new NoMatchException("Invalid data value '" + typeAndData[1] + "'");
                }

                if (data < 0 && (context.isRestricted() || data != -1)) {
                    data = 0;
                }
            } catch (NumberFormatException e) {
                if (blockType == null) {
                    throw new NoMatchException("Unknown data value '" + typeAndData[1] + "'");
                }

                switch (blockType) {
                    case CLOTH:
                    case STAINED_CLAY:
                    case CARPET:
                        ClothColor col = ClothColor.lookup(typeAndData[1]);
                        if (col == null) {
                            throw new NoMatchException("Unknown wool color '" + typeAndData[1] + "'");
                        }

                        data = col.getID();
                        break;

                    case STEP:
                    case DOUBLE_STEP:
                        BlockType dataType = BlockType.lookup(typeAndData[1]);

                        if (dataType == null) {
                            throw new NoMatchException("Unknown step type '" + typeAndData[1] + "'");
                        }

                        switch (dataType) {
                            case STONE:
                                data = 0;
                                break;
                            case SANDSTONE:
                                data = 1;
                                break;
                            case WOOD:
                                data = 2;
                                break;
                            case COBBLESTONE:
                                data = 3;
                                break;
                            case BRICK:
                                data = 4;
                                break;
                            case STONE_BRICK:
                                data = 5;
                                break;
                            case NETHER_BRICK:
                                data = 6;
                                break;
                            case QUARTZ_BLOCK:
                                data = 7;
                                break;

                            default:
                                throw new NoMatchException("Invalid step type '" + typeAndData[1] + "'");
                        }
                        break;

                    default:
                        throw new NoMatchException("Unknown data value '" + typeAndData[1] + "'");
                }
            }
        }

        // Check if the item is allowed
        Actor actor = context.requireActor();
        if (context.isRestricted() && actor != null && !actor.hasPermission("worldedit.anyblock")
                && worldEdit.getConfiguration().disallowedBlocks.contains(blockId)) {
            throw new DisallowedUsageException("You are not allowed to use '" + input + "'");
        }

        if (blockType == null) {
            return new BaseBlock(blockId, data);
        }

        switch (blockType) {
            case SIGN_POST:
            case WALL_SIGN:
                // Allow special sign text syntax
                String[] text = new String[4];
                text[0] = blockAndExtraData.length > 1 ? blockAndExtraData[1] : "";
                text[1] = blockAndExtraData.length > 2 ? blockAndExtraData[2] : "";
                text[2] = blockAndExtraData.length > 3 ? blockAndExtraData[3] : "";
                text[3] = blockAndExtraData.length > 4 ? blockAndExtraData[4] : "";
                return new SignBlock(blockType.getID(), data, text);

            case MOB_SPAWNER:
                // Allow setting mob spawn type
                if (blockAndExtraData.length > 1) {
                    String mobName = blockAndExtraData[1];
                    for (MobType mobType : MobType.values()) {
                        if (mobType.getName().toLowerCase().equals(mobName.toLowerCase())) {
                            mobName = mobType.getName();
                            break;
                        }
                    }
                    if (!worldEdit.getServer().isValidMobType(mobName)) {
                        throw new NoMatchException("Unknown mob type '" + mobName + "'");
                    }
                    return new MobSpawnerBlock(data, mobName);
                } else {
                    return new MobSpawnerBlock(data, MobType.PIG.getName());
                }

            case NOTE_BLOCK:
                // Allow setting note
                if (blockAndExtraData.length <= 1) {
                    return new NoteBlock(data, (byte) 0);
                }

                byte note = Byte.parseByte(blockAndExtraData[1]);
                if (note < 0 || note > 24) {
                    throw new InputParseException("Out of range note value: '" + blockAndExtraData[1] + "'");
                }

                return new NoteBlock(data, note);

            case HEAD:
                // allow setting type/player/rotation
                if (blockAndExtraData.length <= 1) {
                    return new SkullBlock(data);
                }

                byte rot = 0;
                String type = "";
                try {
                    rot = Byte.parseByte(blockAndExtraData[1]);
                } catch (NumberFormatException e) {
                    type = blockAndExtraData[1];
                    if (blockAndExtraData.length > 2) {
                        try {
                            rot = Byte.parseByte(blockAndExtraData[2]);
                        } catch (NumberFormatException e2) {
                            throw new InputParseException("Second part of skull metadata should be a number.");
                        }
                    }
                }
                byte skullType = 0;
                // type is either the mob type or the player name
                // sorry for the four minecraft accounts named "skeleton", "wither", "zombie", or "creeper"
                if (!type.isEmpty()) {
                    if (type.equalsIgnoreCase("skeleton")) skullType = 0;
                    else if (type.equalsIgnoreCase("wither")) skullType = 1;
                    else if (type.equalsIgnoreCase("zombie")) skullType = 2;
                    else if (type.equalsIgnoreCase("creeper")) skullType = 4;
                    else skullType = 3;
                }
                if (skullType == 3) {
                    return new SkullBlock(data, rot, type.replace(" ", "_")); // valid MC usernames
                } else {
                    return new SkullBlock(data, skullType, rot);
                }

            default:
                return new BaseBlock(blockId, data);
        }
    }

}
