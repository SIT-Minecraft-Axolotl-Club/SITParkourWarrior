package club.sitmc.sitParkourWarrior.map;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.world.block.BlockTypes;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.extent.transform.BlockTransformExtent;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.world.World;
import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Method;

public class SchematicService {
    public boolean saveRegionToSchem(Region region, File targetFile) {
        if (region == null || targetFile == null) {
            return false;
        }
        org.bukkit.World bukkitWorld = Bukkit.getWorld(region.getWorldName());
        if (bukkitWorld == null) {
            return false;
        }
        World weWorld = com.sk89q.worldedit.bukkit.BukkitAdapter.adapt(bukkitWorld);
        BlockVector3 min = BlockVector3.at(region.getMinX(), region.getMinY(), region.getMinZ());
        BlockVector3 max = BlockVector3.at(region.getMaxX(), region.getMaxY(), region.getMaxZ());
        CuboidRegion weRegion = new CuboidRegion(weWorld, min, max);
        BlockArrayClipboard clipboard = new BlockArrayClipboard(weRegion);

        try (EditSession editSession = WorldEdit.getInstance().newEditSessionBuilder().world(weWorld).build()) {
            editSession.setTrackingHistory(false);
            ForwardExtentCopy copy = new ForwardExtentCopy(editSession, weRegion, clipboard, weRegion.getMinimumPoint());
            Operations.complete(copy);
        } catch (Throwable t) {
            return false;
        }

        ClipboardFormat format = ClipboardFormats.findByAlias("schem");
        if (format == null) {
            return false;
        }

        targetFile.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(targetFile); ClipboardWriter writer = format.getWriter(fos)) {
            writer.write(clipboard);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean pasteSchematic(File schemFile, Location origin) {
        if (schemFile == null || origin == null || origin.getWorld() == null) {
            return false;
        }
        if (!schemFile.exists()) {
            return false;
        }
        ClipboardFormat format = ClipboardFormats.findByFile(schemFile);
        if (format == null) {
            return false;
        }
        org.bukkit.World bukkitWorld = origin.getWorld();
        World weWorld = com.sk89q.worldedit.bukkit.BukkitAdapter.adapt(bukkitWorld);
        try (FileInputStream fis = new FileInputStream(schemFile); ClipboardReader reader = format.getReader(fis)) {
            Clipboard clipboard = reader.read();
            try (EditSession editSession = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .build()) {
                editSession.setTrackingHistory(false);
                tryDisableSideEffects(editSession);

                ClipboardHolder holder = new ClipboardHolder(clipboard);
                Operation operation = holder.createPaste(editSession)
                        .to(BlockVector3.at(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ()))
                        .ignoreAirBlocks(false)
                        .build();
                Operations.complete(operation);
                editSession.flushSession();
                return true;
            }
        } catch (IOException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Pastes a schematic with every block reflected across the mirror plane
     * that runs through the middle of the box being pasted into.
     *
     * <p>{@code planeSum} is the sum of that box's minimum and maximum
     * coordinate on {@code axis} (both in world coordinates); it is the same
     * plane the level's points are mirrored on. The paste alignment point
     * stays the box's minimum corner and the reflected copy keeps the original
     * origin, so every reflected block lands exactly on its mirrored position
     * inside the paste box and the mirrored copy covers only the mirrored
     * footprint of the schematic.</p>
     */
    public boolean pasteSchematicMirrored(File schemFile, Location origin, MirrorAxis axis, int planeSum) {
        if (schemFile == null || origin == null || origin.getWorld() == null) {
            return false;
        }
        if (!schemFile.exists() || axis == null || axis == MirrorAxis.NONE) {
            return false;
        }
        ClipboardFormat format = ClipboardFormats.findByFile(schemFile);
        if (format == null) {
            return false;
        }
        org.bukkit.World bukkitWorld = origin.getWorld();
        World weWorld = com.sk89q.worldedit.bukkit.BukkitAdapter.adapt(bukkitWorld);
        try (FileInputStream fis = new FileInputStream(schemFile); ClipboardReader reader = format.getReader(fis)) {
            BlockVector3 pasteTo = BlockVector3.at(origin.getBlockX(), origin.getBlockY(),
                    origin.getBlockZ());
            Clipboard clipboard = mirror(reader.read(), axis, planeSum, pasteTo);
            if (clipboard == null) {
                return false;
            }
            try (EditSession editSession = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .build()) {
                editSession.setTrackingHistory(false);
                tryDisableSideEffects(editSession);

                ClipboardHolder holder = new ClipboardHolder(clipboard);
                Operation operation = holder.createPaste(editSession)
                        .to(BlockVector3.at(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ()))
                        .ignoreAirBlocks(false)
                        .build();
                Operations.complete(operation);
                editSession.flushSession();
                return true;
            }
        } catch (IOException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Returns a copy of the clipboard reflected across the same mirror plane
     * the level's points use, expressed in clipboard coordinates through the
     * paste target {@code pasteTo}.
     *
     * <p>{@code planeSum} is the sum of the paste box's minimum and maximum
     * coordinate on {@code axis}. The copy keeps the original origin and is
     * trimmed to the mirrored box, so pasting it at {@code pasteTo} flips every
     * block across that plane without clearing any space the unmirrored
     * schematic would not touch.</p>
     *
     * <p>Every block is read at the reflected coordinate inside the source
     * clipboard and its block state is reflected with the same transform, so the
     * structure itself changes place and not only the facing of stairs, torches
     * and other directional blocks.</p>
     *
     * Returns {@code null} when the reflection cannot be built.
     */
    public static Clipboard mirror(Clipboard clipboard, MirrorAxis axis, int planeSum, BlockVector3 pasteTo) {
        if (clipboard == null || axis == null || axis == MirrorAxis.NONE) {
            return clipboard;
        }
        if (pasteTo == null) {
            return null;
        }
        try {
            com.sk89q.worldedit.regions.Region region = clipboard.getRegion();
            BlockVector3 min = region.getMinimumPoint();
            BlockVector3 max = region.getMaximumPoint();
            BlockVector3 origin = clipboard.getOrigin();
            boolean alongX = axis == MirrorAxis.X;
            // Pasting aligns the clipboard origin onto pasteTo, so the world
            // plane planeSum is this plane in clipboard coordinates.
            int sum = alongX
                    ? planeSum - 2 * pasteTo.getX() + 2 * origin.getX()
                    : planeSum - 2 * pasteTo.getZ() + 2 * origin.getZ();
            int sourceMin = alongX ? min.getX() : min.getZ();
            int sourceMax = alongX ? max.getX() : max.getZ();
            int flippedMin = sum - sourceMax;
            int flippedMax = sum - sourceMin;
            // No overlap check here: every block of the flipped box is read at
            // the reflected source coordinate, so it always maps back inside the
            // source box. Rejecting a box that does not overlap its
            // own mirror image would silently drop the mirroring of any state
            // whose box sits entirely on one side of the level's centre plane.
            // The mirrored copy covers exactly the flipped box and nothing else:
            // that is the mirrored footprint of the source box, so the paste
            // clears/pastes the same amount of space an unmirrored paste of this
            // clipboard would. Widening the result to the union of the original
            // and flipped box would write air over everything in between, wiping
            // level structure the state does not own on every rotation.
            CuboidRegion copyRegion = alongX
                    ? new CuboidRegion(BlockVector3.at(flippedMin, min.getY(), min.getZ()),
                            BlockVector3.at(flippedMax, max.getY(), max.getZ()))
                    : new CuboidRegion(BlockVector3.at(min.getX(), min.getY(), flippedMin),
                            BlockVector3.at(max.getX(), max.getY(), flippedMax));
            AffineTransform transform = alongX
                    ? new AffineTransform(-1, 0, 0, sum, 0, 1, 0, 0, 0, 0, 1, 0)
                    : new AffineTransform(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, -1, sum);
            BlockArrayClipboard result = new BlockArrayClipboard(copyRegion.clone());
            result.setOrigin(origin);
            // BlockTransformExtent only rewrites block states, it does not remap
            // coordinates. Feeding it to a forward copy therefore copies every
            // block at its original position and only flips the facing of stairs,
            // torches and the like. Read the source at the reflected coordinate
            // and reflect the state read there instead, so each block really
            // lands on its mirrored position inside the mirrored box.
            BlockVector3 copyMin = copyRegion.getMinimumPoint();
            BlockVector3 copyMax = copyRegion.getMaximumPoint();
            for (int y = copyMin.getY(); y <= copyMax.getY(); y++) {
                for (int z = copyMin.getZ(); z <= copyMax.getZ(); z++) {
                    for (int x = copyMin.getX(); x <= copyMax.getX(); x++) {
                        BlockVector3 target = BlockVector3.at(x, y, z);
                        BlockVector3 source = alongX
                                ? BlockVector3.at(sum - x, y, z)
                                : BlockVector3.at(x, y, sum - z);
                        result.setBlock(target,
                                BlockTransformExtent.transform(clipboard.getFullBlock(source), transform));
                    }
                }
            }
            return result;
        } catch (Throwable t) {
            return null;
        }
    }

    public boolean clearRegion(Region region) {
        if (region == null) {
            return false;
        }
        org.bukkit.World bukkitWorld = Bukkit.getWorld(region.getWorldName());
        if (bukkitWorld == null) {
            return false;
        }
        World weWorld = com.sk89q.worldedit.bukkit.BukkitAdapter.adapt(bukkitWorld);
        BlockVector3 min = BlockVector3.at(region.getMinX(), region.getMinY(), region.getMinZ());
        BlockVector3 max = BlockVector3.at(region.getMaxX(), region.getMaxY(), region.getMaxZ());
        CuboidRegion weRegion = new CuboidRegion(weWorld, min, max);
        try (EditSession editSession = WorldEdit.getInstance().newEditSessionBuilder().world(weWorld).build()) {
            editSession.setTrackingHistory(false);
            tryDisableSideEffects(editSession);
            editSession.setBlocks(weRegion, BlockTypes.AIR.getDefaultState());
            editSession.flushSession();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void tryDisableSideEffects(EditSession editSession) {
        try {
            Class<?> sideEffectSetClass = Class.forName("com.sk89q.worldedit.world.block.SideEffectSet");
            Method noneMethod = sideEffectSetClass.getMethod("none");
            Object noneSet = noneMethod.invoke(null);
            Method setSideEffect = EditSession.class.getMethod("setSideEffectApplier", sideEffectSetClass);
            setSideEffect.invoke(editSession, noneSet);
        } catch (Throwable ignored) {
            // Fallback to default behavior when side effect API is not available.
        }
    }
}
