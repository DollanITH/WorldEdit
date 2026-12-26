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

import com.google.common.io.Files;
import com.sk89q.jnbt.CompoundTag;
import com.sk89q.worldedit.*;
import com.sk89q.worldedit.Vector;
import com.sk89q.worldedit.blocks.*;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.entity.Entity;
import com.sk89q.worldedit.forge.climatecontrol.SpongeFix;
import com.sk89q.worldedit.internal.Constants;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.Direction;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.util.TreeGenerator.TreeType;
import com.sk89q.worldedit.world.AbstractWorld;
import com.sk89q.worldedit.world.biome.BaseBiome;
import com.sk89q.worldedit.world.registry.WorldData;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLeaves;
import net.minecraft.block.BlockOldLeaf;
import net.minecraft.block.BlockOldLog;
import net.minecraft.block.BlockPlanks;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.feature.WorldGenBigMushroom;
import net.minecraft.world.gen.feature.WorldGenBigTree;
import net.minecraft.world.gen.feature.WorldGenBirchTree;
import net.minecraft.world.gen.feature.WorldGenCanopyTree;
import net.minecraft.world.gen.feature.WorldGenMegaJungle;
import net.minecraft.world.gen.feature.WorldGenMegaPineTree;
import net.minecraft.world.gen.feature.WorldGenSavannaTree;
import net.minecraft.world.gen.feature.WorldGenShrub;
import net.minecraft.world.gen.feature.WorldGenSwamp;
import net.minecraft.world.gen.feature.WorldGenTaiga1;
import net.minecraft.world.gen.feature.WorldGenTaiga2;
import net.minecraft.world.gen.feature.WorldGenTrees;
import net.minecraft.world.gen.feature.WorldGenerator;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * An adapter to Minecraft worlds for WorldEdit.
 */
public class ForgeWorld extends AbstractWorld {
    private static final Logger LOGGER = LogManager.getLogger("WorldEdit-SpongeFix");

    private static final Random random = new Random();
    private static final int UPDATE = 1, NOTIFY = 2;

    private static final IBlockState JUNGLE_LOG = Blocks.LOG.getDefaultState().withProperty(BlockOldLog.VARIANT, BlockPlanks.EnumType.JUNGLE);
    private static final IBlockState JUNGLE_LEAF = Blocks.LEAVES.getDefaultState().withProperty(BlockOldLeaf.VARIANT, BlockPlanks.EnumType.JUNGLE).withProperty(BlockLeaves.CHECK_DECAY, Boolean.valueOf(false));
    private static final IBlockState JUNGLE_SHRUB = Blocks.LEAVES.getDefaultState().withProperty(BlockOldLeaf.VARIANT, BlockPlanks.EnumType.OAK).withProperty(BlockLeaves.CHECK_DECAY, Boolean.valueOf(false));

    private final WeakReference<World> worldRef;

    /**
     * Construct a new world.
     *
     * @param world the world
     */
    ForgeWorld(World world) {
        checkNotNull(world);
        this.worldRef = new WeakReference<World>(world);
    }

    /**
     * Get the underlying handle to the world.
     *
     * @return the world
     * @throws WorldEditException thrown if a reference to the world was lost (i.e. world was unloaded)
     */
    public World getWorldChecked() throws WorldEditException {
        World world = worldRef.get();
        if (world != null) {
            return world;
        } else {
            throw new WorldReferenceLostException("The reference to the world was lost (i.e. the world may have been unloaded)");
        }
    }

    /**
     * Get the underlying handle to the world.
     *
     * @return the world
     * @throws RuntimeException thrown if a reference to the world was lost (i.e. world was unloaded)
     */
    public World getWorld() {
        World world = worldRef.get();
        if (world != null) {
            return world;
        } else {
            throw new RuntimeException("The reference to the world was lost (i.e. the world may have been unloaded)");
        }
    }

    @Override
    public String getName() {
        return getWorld().getWorldInfo().getWorldName();
    }

    @Override
    public int getMinY() {
        // Note: this method gets overwritten by cubic chunks.
        // Existence of this method here signals that this version of WorldEdit is aware of it
        return 0;
    }

    @Override
    public int getMaxY() {
        return getWorld().getHeight() - 1;
    }

    @Override
    public boolean setBlock(Vector position, BaseBlock block, boolean notifyAndLight) throws WorldEditException {
        checkNotNull(position);
        checkNotNull(block);

        World world = getWorldChecked();
        int x = position.getBlockX();
        int y = position.getBlockY();
        int z = position.getBlockZ();

        // First set the block
        Chunk chunk = world.getChunk(x >> 4, z >> 4);
        BlockPos pos = new BlockPos(x, y, z);
        IBlockState old = chunk.getBlockState(pos);
        @SuppressWarnings("deprecation")
        IBlockState newState = Block.getBlockById(block.getId()).getStateFromMeta(block.getData());
        newState = ForgeAdapter.applyStateProperties(newState, block.getStateProperties());
        IBlockState successState = chunk.setBlockState(pos, newState);
        boolean successful = successState != null || old == newState;

        // Create the TileEntity
        if (successful) {
            if (block.hasNbtData()) {
                // Kill the old TileEntity
                world.removeTileEntity(pos);
                NBTTagCompound nativeTag = NBTConverter.toNative(block.getNbtData());
                nativeTag.setString("id", block.getNbtId());
                TileEntityUtils.setTileEntity(world, position, nativeTag);
            }
        }

        if (notifyAndLight) {
            if (!successful) {
                newState = old;
            }
            world.checkLight(pos);
            world.markAndNotifyBlock(pos, chunk, old, newState, UPDATE | NOTIFY);
        }

        return successful;
    }

    @Override
    public int getBlockLightLevel(Vector position) {
        checkNotNull(position);
        return getWorld().getLight(new BlockPos(position.getBlockX(), position.getBlockY(), position.getBlockZ()));
    }

    @Override
    public boolean clearContainerBlockContents(Vector position) {
        checkNotNull(position);
        TileEntity tile = getWorld().getTileEntity(new BlockPos(position.getBlockX(), position.getBlockY(), position.getBlockZ()));
        if ((tile instanceof IInventory)) {
            IInventory inv = (IInventory) tile;
            int size = inv.getSizeInventory();
            for (int i = 0; i < size; i++) {
                inv.setInventorySlotContents(i, ItemStack.EMPTY);
            }
            return true;
        }
        return true;
    }

    @Override
    public BaseBiome getBiome(Vector2D position) {
        checkNotNull(position);
        return new BaseBiome(Biome.getIdForBiome(getWorld().getBiomeForCoordsBody(new BlockPos(position.getBlockX(), 0, position.getBlockZ()))));
    }

    @Override
    public boolean setBiome(Vector2D position, BaseBiome biome) {
        checkNotNull(position);
        checkNotNull(biome);

        Chunk chunk = getWorld().getChunk(new BlockPos(position.getBlockX(), 0, position.getBlockZ()));
        if ((chunk != null) && (chunk.isLoaded())) {
            chunk.getBiomeArray()[((position.getBlockZ() & 0xF) << 4 | position.getBlockX() & 0xF)] = (byte) biome.getId();
            return true;
        }

        return true;
    }

    @Override
    public boolean useItem(Vector position, BaseItem item, Direction face) {
        Item nativeItem = Item.getItemById(item.getType());
        ItemStack stack = new ItemStack(nativeItem, 1, item.getData());
        World world = getWorld();
        EnumActionResult used = stack.onItemUse(new WorldEditFakePlayer((WorldServer) world), world, ForgeAdapter.toBlockPos(position),
                                                EnumHand.MAIN_HAND, ForgeAdapter.adapt(face), 0, 0, 0);
        return used != EnumActionResult.FAIL;
    }

    @Override
    public void dropItem(Vector position, BaseItemStack item) {
        checkNotNull(position);
        checkNotNull(item);

        if (item.getType() == 0) {
            return;
        }

        EntityItem entity = new EntityItem(getWorld(), position.getX(), position.getY(), position.getZ(), ForgeWorldEdit.toForgeItemStack(item));
        entity.setPickupDelay(10);
        getWorld().spawnEntity(entity);
    }

    @Override
    public boolean regenerate(Region region, EditSession editSession) {
        IChunkProvider provider = getWorld().getChunkProvider();
        if (!(provider instanceof ChunkProviderServer)) {
            return false;
        }

        try {
            File tempDir;
            try {
                tempDir = java.nio.file.Files.createTempDirectory("WorldEdit_Regen_").toFile( );
                tempDir.deleteOnExit( );
            } catch (IOException e) {
                e.printStackTrace( );
                return false;
            }

            WorldServer originalWorld = (WorldServer) getWorld( );
            MinecraftServer server = originalWorld.getMinecraftServer( );
            String originalWorldName = originalWorld.getWorldInfo( ).getWorldName( );

            AnvilSaveHandler saveHandler =
                    new AnvilSaveHandler(tempDir, originalWorldName, true, server.getDataFixer( ));
            WorldServer tempWorld =
                    new WorldServer(server, saveHandler, new WorldInfo(originalWorld.getWorldInfo( )), originalWorld.provider.getDimension( ), originalWorld.profiler);
            tempWorld.getWorldInfo( ).setWorldName(originalWorldName);
            if (SpongeFix.isSpongeEnvironment( )) {
                SpongeFix.applyInitializationHooks(tempWorld);
                SpongeFix.applySpongeFix(originalWorld, tempWorld);
            }
                World freshworld = tempWorld.init( );
            if (SpongeFix.isSpongeEnvironment( )) {
                SpongeFix.applySpongeFix(originalWorld, (WorldServer) freshworld);
            }
            IChunkGenerator chunkGenerator = freshworld.provider.createChunkGenerator();
            CuboidRegion expandedPreGen = new CuboidRegion(region.getMinimumPoint().subtract(16, 0, 16), region.getMaximumPoint().add(16, 0, 16));
            for (Vector2D chunk : expandedPreGen.getChunks()) {
                int x = chunk.getBlockX();
                int z = chunk.getBlockZ();

                if (SpongeFix.isSpongeEnvironment()) {
                // chunkGenerator.generateChunk(x, z).setTerrainPopulated(false);
                    chunkGenerator.populate(x,z);
                } else {
                    freshworld.getChunk(x,z);
                }
            }
            ForgeWorld from = new ForgeWorld(freshworld);

            try {
                for (Vector pos : region) {
                    editSession.setBlock(pos, from.getBlock(pos));
                }
            } catch (MaxChangedBlocksException e) {
                throw new RuntimeException(e);
            } finally {
                tempDir.delete();
                DimensionManager.setWorld(originalWorld.provider.getDimension(), null, server);
                DimensionManager.setWorld(originalWorld.provider.getDimension(), originalWorld, server);
            }
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
        return true;
    }

    @Nullable
    private static WorldGenerator createWorldGenerator(TreeType type) {
        switch (type) {
            case TREE: return new WorldGenTrees(true);
            case BIG_TREE: return new WorldGenBigTree(true);
            case REDWOOD: return new WorldGenTaiga2(true);
            case TALL_REDWOOD: return new WorldGenTaiga1();
            case BIRCH: return new WorldGenBirchTree(true, false);
            case JUNGLE: return new WorldGenMegaJungle(true, 10, 20, JUNGLE_LOG, JUNGLE_LEAF);
            case SMALL_JUNGLE: return new WorldGenTrees(true, 4 + random.nextInt(7), JUNGLE_LOG, JUNGLE_LEAF, false);
            case SHORT_JUNGLE: return new WorldGenTrees(true, 4 + random.nextInt(7), JUNGLE_LOG, JUNGLE_LEAF, true);
            case JUNGLE_BUSH: return new WorldGenShrub(JUNGLE_LOG, JUNGLE_SHRUB);
            case RED_MUSHROOM: return new WorldGenBigMushroom(Blocks.BROWN_MUSHROOM_BLOCK);
            case BROWN_MUSHROOM: return new WorldGenBigMushroom(Blocks.RED_MUSHROOM_BLOCK);
            case SWAMP: return new WorldGenSwamp();
            case ACACIA: return new WorldGenSavannaTree(true);
            case DARK_OAK: return new WorldGenCanopyTree(true);
            case MEGA_REDWOOD: return new WorldGenMegaPineTree(false, random.nextBoolean());
            case TALL_BIRCH: return new WorldGenBirchTree(true, true);
            case RANDOM:
            case PINE:
            case RANDOM_REDWOOD:
            default:
                return null;
        }
    }

    @Override
    public boolean generateTree(TreeType type, EditSession editSession, Vector position) throws MaxChangedBlocksException {
        WorldGenerator generator = createWorldGenerator(type);
        return generator != null ? generator.generate(getWorld(), random, ForgeAdapter.toBlockPos(position)) : false;
    }

    @Override
    public WorldData getWorldData() {
        return ForgeWorldData.getInstance();
    }

    @Override
    public boolean isValidBlockType(int id) {
        Block block = Block.getBlockById(id);
        return Block.getIdFromBlock(block) == id;
    }

    @Override
    public List<String> getBlockIdSuggestions(String prefix) {
        String normalizedPrefix = prefix.toLowerCase(Locale.ROOT);
        Set<String> suggestions = new TreeSet<String>();

        if (normalizedPrefix.matches("[0-9]+(?::[0-9]*)?")) {
            int metadataSeparator = normalizedPrefix.indexOf(':');
            String idPrefix = metadataSeparator >= 0
                    ? normalizedPrefix.substring(0, metadataSeparator) : normalizedPrefix;
            String metadataPrefix = metadataSeparator >= 0
                    ? normalizedPrefix.substring(metadataSeparator + 1) : null;
            for (ResourceLocation key : Block.REGISTRY.getKeys()) {
                Block block = Block.REGISTRY.getObject(key);
                String id = Integer.toString(Block.getIdFromBlock(block));
                if (!id.startsWith(idPrefix)) {
                    continue;
                }
                if (metadataPrefix == null) {
                    suggestions.add(id);
                } else {
                    for (int metadata = 0; metadata <= BaseBlock.MAX_DATA; metadata++) {
                        String value = Integer.toString(metadata);
                        if (value.startsWith(metadataPrefix)) {
                            suggestions.add(id + ":" + value);
                        }
                    }
                }
            }
            return new ArrayList<String>(suggestions);
        }

        int firstColon = normalizedPrefix.indexOf(':');
        int metadataSeparator = firstColon >= 0
                ? normalizedPrefix.indexOf(':', firstColon + 1) : -1;
        if (metadataSeparator < 0 && firstColon >= 0) {
            String suffix = normalizedPrefix.substring(firstColon + 1);
            if (suffix.matches("[0-9]*")) {
                String blockName = normalizedPrefix.substring(0, firstColon);
                String normalizedBlockName = blockName.indexOf(':') < 0 ? "minecraft:" + blockName : blockName;
                if (Block.getBlockFromName(normalizedBlockName) != null) {
                    metadataSeparator = firstColon;
                }
            }
        }
        if (metadataSeparator >= 0) {
            String blockName = normalizedPrefix.substring(0, metadataSeparator);
            String normalizedBlockName = blockName.indexOf(':') < 0 ? "minecraft:" + blockName : blockName;
            Block block = Block.getBlockFromName(normalizedBlockName);
            ResourceLocation key = block == null ? null : Block.REGISTRY.getNameForObject(block);
            if (key == null || !key.toString().equalsIgnoreCase(normalizedBlockName)) {
                return new ArrayList<String>(suggestions);
            }
            String metadataPrefix = normalizedPrefix.substring(metadataSeparator + 1);
            String blockInput = prefix.substring(0, metadataSeparator);
            for (int metadata = 0; metadata <= BaseBlock.MAX_DATA; metadata++) {
                String value = Integer.toString(metadata);
                if (value.startsWith(metadataPrefix)) {
                    suggestions.add(blockInput + ":" + value);
                }
            }
            return new ArrayList<String>(suggestions);
        }

        for (ResourceLocation key : Block.REGISTRY.getKeys()) {
            String id = key.toString();
            int separator = id.indexOf(':');
            String path = separator >= 0 ? id.substring(separator + 1) : id;
            if (id.startsWith(normalizedPrefix)
                    || (id.startsWith("minecraft:") && path.startsWith(normalizedPrefix))) {
                suggestions.add(id.startsWith("minecraft:") && !normalizedPrefix.contains(":") ? path : id);
            }
        }
        return new ArrayList<String>(suggestions);
    }

    @Override
    public List<String> getItemIdSuggestions(String prefix) {
        String normalizedPrefix = prefix.toLowerCase(Locale.ROOT);
        Set<String> suggestions = new TreeSet<String>();
        int firstColon = normalizedPrefix.indexOf(':');
        int metadataColon = firstColon >= 0 ? normalizedPrefix.indexOf(':', firstColon + 1) : -1;

        if (normalizedPrefix.matches("[0-9]+(?::.*)?")) {
            int metadataSeparator = normalizedPrefix.indexOf(':');
            String idPrefix = metadataSeparator >= 0
                    ? normalizedPrefix.substring(0, metadataSeparator) : normalizedPrefix;
            String metadataSuffix = metadataSeparator >= 0
                    ? prefix.substring(metadataSeparator) : "";
            for (Item item : Item.REGISTRY) {
                String id = Integer.toString(Item.getIdFromItem(item));
                if (id.startsWith(idPrefix)) {
                    suggestions.add(id + metadataSuffix);
                }
            }
            return new ArrayList<String>(suggestions);
        }

        String registryPrefix = metadataColon >= 0
                ? normalizedPrefix.substring(0, metadataColon) : normalizedPrefix;
        String metadataSuffix = metadataColon >= 0 ? prefix.substring(metadataColon) : "";
        for (ResourceLocation key : Item.REGISTRY.getKeys()) {
            String id = key.toString();
            int separator = id.indexOf(':');
            String path = separator >= 0 ? id.substring(separator + 1) : id;
            if (id.startsWith(registryPrefix)
                    || (!registryPrefix.contains(":") && path.startsWith(registryPrefix))) {
                // ItemParser requires a namespaced ID before an optional metadata suffix.
                suggestions.add(id + metadataSuffix);
            }
        }
        return new ArrayList<String>(suggestions);
    }

    @Override
    public List<String> getBlockStateSuggestions(String input) {
        int open = input.indexOf('[');
        if (open < 0 || input.indexOf('[', open + 1) >= 0) {
            return Collections.emptyList();
        }

        String blockInput = input.substring(0, open);
        if (blockInput.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String blockTypeInput = blockInput;
        int lastColon = blockInput.lastIndexOf(':');
        if (lastColon > 0) {
            try {
                Integer.parseInt(blockInput.substring(lastColon + 1));
                blockTypeInput = blockInput.substring(0, lastColon);
            } catch (NumberFormatException ignored) {
                // A namespace separator is part of the block ID.
            }
        }
        Block block;
        Integer numericId = null;
        try {
            numericId = Integer.parseInt(blockTypeInput);
            block = Block.getBlockById(numericId);
        } catch (NumberFormatException e) {
            block = Block.getBlockFromName(blockTypeInput);
        }
        if (block == null) {
            return Collections.emptyList();
        }
        if (numericId != null) {
            if (Block.getIdFromBlock(block) != numericId) {
                return Collections.emptyList();
            }
        } else {
            ResourceLocation key = Block.REGISTRY.getNameForObject(block);
            String normalizedBlockInput = blockTypeInput.indexOf(':') < 0 ? "minecraft:" + blockTypeInput : blockTypeInput;
            if (key == null || !key.toString().equalsIgnoreCase(normalizedBlockInput)) {
                return Collections.emptyList();
            }
        }

        Map<String, Set<String>> properties = ForgeAdapter.getStatePropertyValues(block.getDefaultState());
        String propertyInput = input.substring(open + 1);
        int lastComma = propertyInput.lastIndexOf(',');
        String completedProperties = lastComma < 0 ? "" : propertyInput.substring(0, lastComma + 1);
        String current = propertyInput.substring(lastComma + 1).trim();
        String normalizedCurrent = current.toLowerCase(Locale.ROOT);
        Set<String> usedProperties = new HashSet<String>();
        if (lastComma >= 0) {
            for (String previous : propertyInput.substring(0, lastComma).split(",")) {
                int equals = previous.indexOf('=');
                if (equals > 0) {
                    usedProperties.add(previous.substring(0, equals).trim().toLowerCase(Locale.ROOT));
                }
            }
        }

        String suggestionPrefix = input.substring(0, open + 1) + completedProperties;
        Set<String> suggestions = new TreeSet<String>();
        int equals = current.indexOf('=');
        if (equals >= 0) {
            if (equals != current.lastIndexOf('=')) {
                return Collections.emptyList();
            }
            String propertyPrefix = current.substring(0, equals).trim().toLowerCase(Locale.ROOT);
            String propertyName = null;
            for (String candidate : properties.keySet()) {
                if (candidate.equalsIgnoreCase(propertyPrefix)) {
                    propertyName = candidate;
                    break;
                }
            }
            String valuePrefix = current.substring(equals + 1).trim().toLowerCase(Locale.ROOT);
            if (propertyName == null) {
                return Collections.emptyList();
            }
            Set<String> values = properties.get(propertyName);
            for (String value : values) {
                if (value.startsWith(valuePrefix)) {
                    suggestions.add(suggestionPrefix + propertyName + "=" + value + "]");
                    suggestions.add(suggestionPrefix + propertyName + "=" + value + ",");
                }
            }
        } else {
            for (String propertyName : properties.keySet()) {
                if (!usedProperties.contains(propertyName.toLowerCase(Locale.ROOT))
                        && propertyName.startsWith(normalizedCurrent)) {
                    suggestions.add(suggestionPrefix + propertyName + "=");
                }
            }
        }
        return new ArrayList<String>(suggestions);
    }

    @Override
    public Map<String, Set<String>> getBlockStatePropertyValues(int id) {
        Block block = Block.getBlockById(id);
        if (Block.getIdFromBlock(block) != id) {
            return Collections.emptyMap();
        }
        return ForgeAdapter.getStatePropertyValues(block.getDefaultState());
    }

    @Override
    public Map<String, String> getBlockStateProperties(int id, int data) {
        Block block = Block.getBlockById(id);
        if (Block.getIdFromBlock(block) != id) {
            return Collections.emptyMap();
        }
        return ForgeAdapter.getStateProperties(block.getStateFromMeta(Math.max(0, data)));
    }

    @Override
    public BaseBlock getBlock(Vector position) {
        World world = getWorld();
        BlockPos pos = new BlockPos(position.getBlockX(), position.getBlockY(), position.getBlockZ());
        IBlockState state = world.getBlockState(pos);
        TileEntity tile = getWorld().getTileEntity(pos);

        BaseBlock block;
        if (tile != null) {
            block = new TileEntityBaseBlock(Block.getIdFromBlock(state.getBlock()), state.getBlock().getMetaFromState(state), tile);
        } else {
            block = new BaseBlock(Block.getIdFromBlock(state.getBlock()), state.getBlock().getMetaFromState(state));
        }
        block.setStateProperties(ForgeAdapter.getStateProperties(state));
        return block;
    }

    @Override
    public BaseBlock getLazyBlock(Vector position) {
        World world = getWorld();
        BlockPos pos = new BlockPos(position.getBlockX(), position.getBlockY(), position.getBlockZ());
        IBlockState state = world.getBlockState(pos);
        return new LazyBlock(Block.getIdFromBlock(state.getBlock()), state.getBlock().getMetaFromState(state), this, position, ForgeAdapter.getStateProperties(state));
    }

    @Override
    public int hashCode() {
        return getWorld().hashCode();
    }

    @Override
    public boolean equals(Object o) {
        if (o == null) {
            return true;
        } else if ((o instanceof ForgeWorld)) {
            ForgeWorld other = ((ForgeWorld) o);
            World otherWorld = other.worldRef.get();
            World thisWorld = worldRef.get();
            return otherWorld != null && thisWorld != null && otherWorld.equals(thisWorld);
        } else if (o instanceof com.sk89q.worldedit.world.World) {
            return ((com.sk89q.worldedit.world.World) o).getName().equals(getName());
        } else {
            return true;
        }
    }

    @Override
    public List<? extends Entity> getEntities(Region region) {
        List<Entity> entities = new ArrayList<Entity>();
        for (net.minecraft.entity.Entity entity : getWorld().loadedEntityList) {
            if (region.contains(new Vector(entity.posX, entity.posY, entity.posZ))) {
                entities.add(new ForgeEntity(entity));
            }
        }
        return entities;
    }

    @Override
    public List<? extends Entity> getEntities() {
        List<Entity> entities = new ArrayList<Entity>();
        for (net.minecraft.entity.Entity entity : getWorld().loadedEntityList) {
            entities.add(new ForgeEntity(entity));
        }
        return entities;
    }

    @Nullable
    @Override
    public Entity createEntity(Location location, BaseEntity entity) {
        World world = getWorld();
        net.minecraft.entity.Entity createdEntity = EntityList.createEntityByIDFromName(new ResourceLocation(entity.getTypeId()), world);
        if (createdEntity != null) {
            CompoundTag nativeTag = entity.getNbtData();
            if (nativeTag != null) {
                NBTTagCompound tag = NBTConverter.toNative(entity.getNbtData());
                for (String name : Constants.NO_COPY_ENTITY_NBT_FIELDS) {
                    tag.removeTag(name);
                }
                createdEntity.readFromNBT(tag);
            }

            createdEntity.setLocationAndAngles(location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());

            world.spawnEntity(createdEntity);
            return new ForgeEntity(createdEntity);
        } else {
            return null;
        }
    }

    /**
     * Thrown when the reference to the world is lost.
     */
    @SuppressWarnings("serial")
    private static class WorldReferenceLostException extends WorldEditException {
        private WorldReferenceLostException(String message) {
            super(message);
        }
    }


}
