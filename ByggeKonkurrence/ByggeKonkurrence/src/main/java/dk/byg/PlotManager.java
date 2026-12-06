package dk.byg;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Styrer void-verdenen, plot-gitteret, bygning af plots, oprydning og lagring. */
public final class PlotManager {

    private static final String LABEL_TAG = "byg_label_";

    private final ByggePlugin plugin;
    private final File file;
    private final String worldName;
    private final int size, gap, columns, floorY, height;
    private final Material floor, floorAlt, border, pillar, light;

    private final Map<UUID, Integer> assigned = new HashMap<>();
    private final Set<UUID> excluded = new HashSet<>();
    private final Set<Integer> dirty = new HashSet<>();
    private int next = 0;
    private World world;

    public PlotManager(ByggePlugin plugin) {
        this.plugin = plugin;
        FileConfiguration c = plugin.getConfig();
        this.worldName = c.getString("world-name", "byggekonkurrence");
        this.size = Math.max(8, c.getInt("plots.size", 40));
        this.gap = Math.max(4, c.getInt("plots.gap", 20));
        this.columns = Math.max(1, c.getInt("plots.columns", 10));
        this.floorY = c.getInt("plots.floor-y", 64);
        this.height = Math.max(8, c.getInt("plots.build-height", 80));
        this.floor = mat(c.getString("blocks.floor"), Material.GRASS_BLOCK);
        this.floorAlt = mat(c.getString("blocks.floor-alt"), Material.MOSS_BLOCK);
        this.border = mat(c.getString("blocks.border"), Material.SMOOTH_QUARTZ);
        this.pillar = mat(c.getString("blocks.pillar"), Material.QUARTZ_PILLAR);
        this.light = mat(c.getString("blocks.light"), Material.SEA_LANTERN);

        this.file = new File(plugin.getDataFolder(), "data.yml");
        load();
        createWorld();
    }

    private static Material mat(String name, Material def) {
        if (name == null) return def;
        Material m = Material.matchMaterial(name);
        return (m != null && m.isBlock()) ? m : def;
    }

    // ------------------------------------------------------------------ verden

    private void createWorld() {
        world = Bukkit.getWorld(worldName);
        if (world == null) {
            WorldCreator wc = new WorldCreator(worldName);
            wc.generator(new VoidGenerator());
            wc.generateStructures(false);
            world = wc.createWorld();
        }
        if (world == null) {
            throw new IllegalStateException("Kunne ikke oprette verdenen '" + worldName + "'");
        }
        world.setDifficulty(Difficulty.PEACEFUL);
        world.setTime(6000);
        world.setStorm(false);
        Location l = lobby();
        world.setSpawnLocation(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    /** Tom verden: ingen terræn, ingen strukturer. */
    static final class VoidGenerator extends ChunkGenerator {
        @Override
        public Location getFixedSpawnLocation(World world, Random random) {
            return new Location(world, 0.5, 100, 0.5);
        }
    }

    public World world() {
        return world;
    }

    public int floorY() {
        return floorY;
    }

    // ------------------------------------------------------------------ plots

    public Plot plot(int index) {
        int pitch = size + gap;
        return new Plot(index, (index % columns) * pitch, (index / columns) * pitch, size);
    }

    /** Henter spillerens plot. Opretter et nyt hvis create=true og spilleren ikke har et. */
    public Plot plotOf(UUID id, boolean create) {
        Integer idx = assigned.get(id);
        if (idx == null) {
            if (!create) return null;
            idx = next++;
            assigned.put(id, idx);
            dirty.add(idx);
            save();
        }
        return plot(idx);
    }

    /** Finder det plot (hvis nogen) som koordinaterne ligger i. */
    public Plot plotAt(double x, double z) {
        int pitch = size + gap;
        int fx = (int) Math.floor(x);
        int fz = (int) Math.floor(z);
        int cx = Math.floorDiv(fx, pitch);
        int cz = Math.floorDiv(fz, pitch);
        if (cx < 0 || cx >= columns || cz < 0) return null;
        int lx = Math.floorMod(fx, pitch);
        int lz = Math.floorMod(fz, pitch);
        if (lx >= size || lz >= size) return null;
        return plot(cz * columns + cx);
    }

    /** Må man bygge her? Kanten (yderste ring) og gulvet er beskyttet. */
    public boolean inBuildArea(Plot p, Block b) {
        return b.getX() > p.minX() && b.getX() < p.maxX()
                && b.getZ() > p.minZ() && b.getZ() < p.maxZ()
                && b.getY() > floorY && b.getY() <= floorY + height;
    }

    public Location spawn(Plot p) {
        return new Location(world, p.centerX(), floorY + 1, p.minZ() + 3.5, 0f, 0f);
    }

    /** Hvor ekskluderede spillere (spectators) placeres. */
    public Location lobby() {
        Plot p = plot(0);
        return new Location(world, p.centerX(), floorY + 25, p.centerZ(), 0f, 30f);
    }

    public Collection<Plot> assignedPlots() {
        List<Plot> list = new ArrayList<>();
        for (int idx : assigned.values()) list.add(plot(idx));
        return list;
    }

    public void markDirty(Plot p) {
        dirty.add(p.index());
    }

    // ------------------------------------------------------------------ bygning

    /** Bygger plottet hvis gulvet mangler (ny spiller / ny verden). */
    public void ensureBuilt(Plot p, String ownerName) {
        Block center = world.getBlockAt((int) p.centerX(), floorY, (int) p.centerZ());
        if (center.getType().isAir()) {
            buildPlot(p, ownerName);
        }
    }

    public void buildPlot(Plot p, String ownerName) {
        int x0 = p.minX(), x1 = p.maxX(), z0 = p.minZ(), z1 = p.maxZ();

        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
                set(x, floorY - 1, z, Material.DIRT);
                if (edge) {
                    set(x, floorY, z, border);
                } else {
                    set(x, floorY, z, (((x + z) & 1) == 0) ? floor : floorAlt);
                }
            }
        }

        // Hjørnesøjler med lys på toppen
        int[][] corners = {{x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}};
        for (int[] c : corners) {
            for (int dy = 1; dy <= 3; dy++) set(c[0], floorY + dy, c[1], pillar);
            set(c[0], floorY + 4, c[1], light);
        }

        placeLabel(p, ownerName);
    }

    private void set(int x, int y, int z, Material m) {
        world.getBlockAt(x, y, z).setType(m, false);
    }

    private void placeLabel(Plot p, String ownerName) {
        String tag = LABEL_TAG + p.index();
        Location loc = new Location(world, p.centerX(), floorY + 6, p.minZ() + 0.5);

        for (Entity e : world.getNearbyEntities(loc, 3, 3, 3)) {
            if (e.getScoreboardTags().contains(tag)) e.remove();
        }

        world.spawn(loc, TextDisplay.class, td -> {
            td.text(MiniMessage.miniMessage().deserialize(
                    "<gradient:#ffb347:#ffe259><bold><n></bold></gradient>",
                    Placeholder.unparsed("n", ownerName)));
            td.setBillboard(Display.Billboard.CENTER);
            td.setBackgroundColor(Color.fromARGB(90, 0, 0, 0));
            td.setShadowed(true);
            td.setTransformation(new Transformation(
                    new Vector3f(), new AxisAngle4f(), new Vector3f(3f, 3f, 3f), new AxisAngle4f()));
            td.addScoreboardTag(tag);
        });
    }

    /**
     * Rydder alle plots der er blevet bygget i, lag for lag over flere ticks (ingen lag).
     * Fjerner også løse entities (items, armor stands osv.). Kalder done når alt er klart.
     */
    public void clearDirtyPlots(Runnable done) {
        for (Entity e : new ArrayList<>(world.getEntities())) {
            if (e instanceof Player) continue;
            boolean label = false;
            for (String t : e.getScoreboardTags()) {
                if (t.startsWith(LABEL_TAG)) {
                    label = true;
                    break;
                }
            }
            if (!label) e.remove();
        }

        List<Plot> todo = new ArrayList<>();
        for (int i : dirty) todo.add(plot(i));
        dirty.clear();

        if (todo.isEmpty()) {
            done.run();
            return;
        }

        final int maxY = Math.min(floorY + height, world.getMaxHeight() - 1);
        new BukkitRunnable() {
            int y = floorY + 1;

            @Override
            public void run() {
                for (int k = 0; k < 2 && y <= maxY; k++, y++) {
                    for (Plot p : todo) {
                        for (int x = p.minX() + 1; x < p.maxX(); x++) {
                            for (int z = p.minZ() + 1; z < p.maxZ(); z++) {
                                Block b = world.getBlockAt(x, y, z);
                                if (!b.getType().isAir()) b.setType(Material.AIR, false);
                            }
                        }
                    }
                }
                if (y > maxY) {
                    cancel();
                    done.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ------------------------------------------------------------------ grænse (visuel)

    /** Per-spiller world border: spilleren ser en blå mur rundt om sit plot. */
    public void applyBorder(Player p, Plot plot) {
        WorldBorder wb = Bukkit.createWorldBorder();
        wb.setCenter(plot.centerX(), plot.centerZ());
        wb.setSize(plot.size());
        wb.setWarningDistance(3);
        p.setWorldBorder(wb);
    }

    public void clearBorder(Player p) {
        p.setWorldBorder(null);
    }

    // ------------------------------------------------------------------ eksklusion

    public boolean isExcluded(UUID id) {
        return excluded.contains(id);
    }

    public void setExcluded(UUID id, boolean value) {
        if (value) excluded.add(id);
        else excluded.remove(id);
        save();
    }

    // ------------------------------------------------------------------ lagring

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        next = y.getInt("next", 0);
        ConfigurationSection s = y.getConfigurationSection("plots");
        if (s != null) {
            for (String key : s.getKeys(false)) {
                try {
                    int idx = s.getInt(key);
                    assigned.put(UUID.fromString(key), idx);
                    dirty.add(idx); // ukendt tilstand efter genstart -> ryd ved næste start
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        for (String u : y.getStringList("excluded")) {
            try {
                excluded.add(UUID.fromString(u));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next", next);
        for (Map.Entry<UUID, Integer> e : assigned.entrySet()) {
            y.set("plots." + e.getKey(), e.getValue());
        }
        List<String> ex = new ArrayList<>();
        for (UUID u : excluded) ex.add(u.toString());
        y.set("excluded", ex);
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException ex2) {
            plugin.getLogger().warning("Kunne ikke gemme data.yml: " + ex2.getMessage());
        }
    }
}
