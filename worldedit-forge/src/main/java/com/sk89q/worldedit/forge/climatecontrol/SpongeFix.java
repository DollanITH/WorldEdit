package com.sk89q.worldedit.forge.climatecontrol;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class SpongeFix {
    private static final Logger LOGGER = LogManager.getLogger("WorldEdit-SpongeFix");
    private static final AtomicBoolean isSponge = new AtomicBoolean(detectSponge());

    private static boolean detectSponge() {
        try {
            Class.forName("org.spongepowered.api.Sponge");
            LOGGER.info("Sponge environment detected - enabling regeneration fix");
            return true;
        } catch (ClassNotFoundException e) {
            LOGGER.info("Forge environment detected");
            return false;
        }
    }

    public static boolean isSpongeEnvironment() {
        return isSponge.get();
    }

    public static void applyInitializationHooks(WorldServer world) {
        if (!isSponge.get()) return;

        try {
            String[] saveFields = {"canSave", "disableLevelSaving"};
            for (String fieldName : saveFields) {
                try {
                    Field f = WorldServer.class.getDeclaredField(fieldName);
                    f.setAccessible(true);
                    if (fieldName.equals("disableLevelSaving")) {
                        f.setBoolean(world, true);
                    } else {
                        f.setBoolean(world, false);
                    }
                    LOGGER.info("[SpongeFix] Applied initialization hook: {}", fieldName);
                    return;
                } catch (NoSuchFieldException ignored) {}
            }
        } catch (Exception e) {
            LOGGER.warn("[SpongeFix] Failed to apply init hooks: {}", e.getMessage());
        }
    }

    private static void fixChunkProviderWorld(ChunkProviderServer provider, WorldServer correctWorld) {
        try {
            Field worldField = ChunkProviderServer.class.getDeclaredField("world");
            worldField.setAccessible(true);
            worldField.set(provider, correctWorld);
        } catch (Exception e) {
            LOGGER.warn("Failed to fix ChunkProviderServer.world: {}", e.getMessage());
        }
    }

    public static void applySpongeFix(WorldServer originalWorld, WorldServer tempWorld) {
        if (!isSponge.get()) return;

        LOGGER.info("Applying Hybrid Fix (Config Copy + RNG Sync + Deep World Fix)");
        try {
            ChunkProviderServer originalProvider = originalWorld.getChunkProvider();
            ChunkProviderServer tempProvider = tempWorld.getChunkProvider();

            IChunkGenerator originalGen = extractGenerator(originalProvider);
            IChunkGenerator tempGen = extractGenerator(tempProvider);

            if (originalGen != null && tempGen != null) {
                forceSameGenerationSettings(originalWorld, tempWorld);
                copyFields(originalGen, tempGen);
                fixWorldReference(tempGen, tempWorld);
                fixWorldReference(tempProvider, tempWorld);
                syncRandomState(originalGen, tempGen);
                fixWorldReference(tempGen, tempWorld);
                fixWorldReference(tempProvider, tempWorld);
                fixChunkProviderWorld(tempProvider, tempWorld);
                LOGGER.info("World references and RNG state synced.");
            } else {
                LOGGER.warn("Could not extract generators.");
            }

        } catch (Throwable t) {
            LOGGER.error("Critical error in Sponge fix: {}", t.getMessage());
        }
    }


    private static void forceSameGenerationSettings(WorldServer original, WorldServer temp) {
        try {
            Field[] worldFields = WorldServer.class.getDeclaredFields();
            for (Field field : worldFields) {
                String fieldName = field.getName();
                if (fieldName.contains("gen") || fieldName.contains("terrain") || fieldName.contains("dimension")) {
                    try {
                        field.setAccessible(true);
                        Object value = field.get(original);
                        if (value != null) {
                            if (value instanceof ChunkProviderServer) {
                                continue;
                            }
                            field.set(temp, value);
                            LOGGER.debug("Copied world field: {}", fieldName);
                        }
                    } catch (Exception e) {
                        LOGGER.debug("Could not copy world field {}: {}", fieldName, e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Could not force same generation settings: {}", e.getMessage());
        }
    }



    private static void syncRandomSeed(IChunkGenerator originalGen, IChunkGenerator tempGen) {
        try {
            Field seedField = findField(originalGen.getClass(), "seed");
            if (seedField != null) {
                seedField.setAccessible(true);
                long originalSeed = seedField.getLong(originalGen);

                try {
                    Field targetSeed = findField(tempGen.getClass(), "seed");
                    targetSeed.setAccessible(true);
                    targetSeed.setLong(tempGen, originalSeed);
                    LOGGER.info("Successfully synced RNG seed.");
                } catch (Exception e) {
                    LOGGER.warn("Could not set seed on target generator: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            LOGGER.debug("Could not sync random seed: {}", e.getMessage());
        }
    }



    private static void ultimateOverwrite(ChunkProviderServer source, ChunkProviderServer target, WorldServer correctWorld) {
        try {
            copyFields(source, target);

            fixWorldReference(target, correctWorld);

            IChunkGenerator targetGen = extractGenerator(target);
            if (targetGen != null) {
                fixWorldReference(targetGen, correctWorld);
            }

            fixWorldReference(target, correctWorld);

            LOGGER.info("Successfully applied ultimate field overwrite.");
        } catch (Exception e) {
            LOGGER.warn("Failed to apply ultimate field overwrite: {}", e.getMessage());
        }
    }

    private static void copyFields(Object source, Object target) {
        Class<?> currentClass = source.getClass();
        while (currentClass != null && currentClass != Object.class) {
            try {
                for (Field field : currentClass.getDeclaredFields()) {
                    if (field.getType().equals(World.class) || field.getType().equals(WorldServer.class)) {
                        continue;
                    }
                    if (field.getName().startsWith("impl$")) {
                        continue;
                    }

                    if (field.getName().toLowerCase().contains("loader") || field.getName().toLowerCase().contains("saver")) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        Object value = field.get(source);
                        if (value != null) {
                            field.set(target, value);
                            LOGGER.debug("Copied field: {} = {}", field.getName(), value);
                        }
                    } catch (Exception e) {
                        LOGGER.debug("Could not copy field {}: {}", field.getName(), e.getMessage());
                    }
                }
            } catch (Exception e) {
                LOGGER.debug("Error accessing class fields: {}", e.getMessage());
            }
            currentClass = currentClass.getSuperclass();
        }
    }

    private static void fixWorldReference(Object generator, WorldServer correctWorld) {
        try {
            Class<?> currentClass = generator.getClass();
            int fixes = 0;
            while (currentClass != null && currentClass != Object.class) {
                for (Field field : currentClass.getDeclaredFields()) {
                    if (field.getType().equals(World.class) || field.getType().equals(WorldServer.class)) {
                        try {
                            field.setAccessible(true);
                            Object currentWorld = field.get(generator);
                            if (currentWorld != null && currentWorld != correctWorld) {
                                field.set(generator, correctWorld);
                                LOGGER.info("Fixed leaked World reference in field: {}", field.getName());
                                fixes++;
                            }
                        } catch (Exception e) {
                            LOGGER.debug("Failed to fix field {}: {}", field.getName(), e.getMessage());
                        }
                    } else if (!field.getType().isPrimitive() && field.getType() != String.class) {
                        try {
                            field.setAccessible(true);
                            Object nestedObj = field.get(generator);
                            if (nestedObj != null) {
                                fixWorldReference(nestedObj, correctWorld);
                            }
                        } catch (Exception ignored) {}
                    }
                }
                currentClass = currentClass.getSuperclass();
            }
            if (fixes > 0) {
                LOGGER.info("Performed {} World reference fixes for generator.", fixes);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to fix world references: {}", e.getMessage());
        }
    }

    private static IChunkGenerator extractGenerator(Object provider) {
        if (provider == null) return null;
        for (Field field : provider.getClass().getDeclaredFields()) {
            try {
                field.setAccessible(true);
                Object value = field.get(provider);
                if (value instanceof IChunkGenerator) {
                    return (IChunkGenerator) value;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static void syncRandomState(IChunkGenerator originalGen, IChunkGenerator tempGen) {
        try {
            String[] possibleNames = {"random", "rand", "rng", "worldRand", "field_75046_d"};

            Field randomField = null;
            for (String name : possibleNames) {
                randomField = findField(originalGen.getClass(), name);
                if (randomField != null) {
                    LOGGER.info("Found Random field: {}", name);
                    break;
                }
            }

            if (randomField != null) {
                randomField.setAccessible(true);
                Random originalRandom = (Random) randomField.get(originalGen);
                Random tempRandom = (Random) randomField.get(tempGen);

                if (originalRandom != null && tempRandom != null) {
                    Field seedField = findField(Random.class, "seed");
                    if (seedField != null) {
                        seedField.setAccessible(true);
                        seedField.set(tempRandom, seedField.get(originalRandom));
                    }

                    Field nextNextGaussField = findField(Random.class, "nextNextGaussian");
                    Field haveNextGaussField = findField(Random.class, "haveNextNextGaussian");
                    if (nextNextGaussField != null && haveNextGaussField != null) {
                        nextNextGaussField.setAccessible(true);
                        haveNextGaussField.setAccessible(true);
                        nextNextGaussField.set(tempRandom, nextNextGaussField.get(originalRandom));
                        haveNextGaussField.set(tempRandom, haveNextGaussField.get(originalRandom));
                    }
                    LOGGER.info("Random state fully synced.");
                } else {
                    LOGGER.warn("Random object is null in one of the generators.");
                }
            } else {
                LOGGER.warn("Could not find Random field in generator {}. Tried: {}", originalGen.getClass().getSimpleName(), Arrays.toString(possibleNames));
            }
        } catch (Exception e) {
            LOGGER.warn("Could not sync random state: {}", e.getMessage());
            e.printStackTrace();
        }
    }




    private static Random extractRandom(Object obj) {
        if (obj == null) return null;
        for (String name : new String[]{"rand", "random", "rng"}) {
            try {
                Field f = findField(obj.getClass(), name);
                if (f != null) {
                    f.setAccessible(true);
                    Object val = f.get(obj);
                    if (val instanceof Random) return (Random) val;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static void copyRandomState(Random src, Random dest) {
        try {
            Field seedField = findField(Random.class, "seed");
            if (seedField != null) {
                seedField.setAccessible(true);
                Object seedObj = seedField.get(src);
                if (seedObj instanceof java.util.concurrent.atomic.AtomicLong) {
                    long seed = ((java.util.concurrent.atomic.AtomicLong) seedObj).get();
                    dest.setSeed(seed);
                    try {
                        Field gaussField = findField(Random.class, "nextNextGaussian");
                        Field haveNextGaussField = findField(Random.class, "haveNextNextGaussian");
                        if (gaussField != null && haveNextGaussField != null) {
                            gaussField.setAccessible(true);
                            haveNextGaussField.setAccessible(true);
                            gaussField.set(dest, gaussField.get(src));
                            haveNextGaussField.set(dest, haveNextGaussField.get(src));
                        }
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception e) {}
    }

    private static Field findField(Class<?> clazz, String name) {
        try {
            return clazz.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            Class<?> superClass = clazz.getSuperclass();
            if (superClass != null) {
                return findField(superClass, name);
            }
            return null;
        }
    }
}
