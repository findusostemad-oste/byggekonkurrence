package dk.byg;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Spillets tilstand, timer, bossbar og effekter. */
public final class GameManager {

    public enum State { IDLE, STARTING, RUNNING, PAUSED, FINISHED }

    static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String PREFIX = "<gradient:#ffb347:#ffe259><bold>BYG</bold></gradient> <dark_gray>»</dark_gray> ";

    private final ByggePlugin plugin;
    private final PlotManager plots;
    private final Random random = new Random();

    private final BossBar bar = BossBar.bossBar(Component.empty(), 1f,
            BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_20);

    private State state = State.IDLE;
    private String topic = "Ikke valgt endnu";
    private int total;
    private int remaining;
    private long tick;
    private BukkitTask ticker;
    private BukkitTask countdown;

    public GameManager(ByggePlugin plugin, PlotManager plots) {
        this.plugin = plugin;
        this.plots = plots;
        this.total = Math.max(1, plugin.getConfig().getInt("default-minutes", 30)) * 60;
        this.remaining = total;
    }

    // ------------------------------------------------------------------ hjælpere

    /** Besked med præfix. */
    public static Component msg(String mini, TagResolver... resolvers) {
        return MM.deserialize(PREFIX + mini, resolvers);
    }

    public State state() {
        return state;
    }

    public String topic() {
        return topic;
    }

    public int totalSeconds() {
        return total;
    }

    public boolean isBuilding() {
        return state == State.RUNNING;
    }

    /** Skal spilleren holdes inde på sit plot lige nu? */
    public boolean isConfined(Player p) {
        return state != State.FINISHED
                && !plots.isExcluded(p.getUniqueId())
                && !p.hasPermission("byg.bypass");
    }

    public List<Player> participants() {
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!plots.isExcluded(p.getUniqueId())) list.add(p);
        }
        return list;
    }

    public static String formatTime(int seconds) {
        int h = seconds / 3600;
        int m = (seconds % 3600) / 60;
        int s = seconds % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%02d:%02d", m, s);
    }

    private void broadcast(Component c) {
        Bukkit.getServer().sendMessage(c);
    }

    private void sound(Sound s, float volume, float pitch) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), s, volume, pitch);
        }
    }

    private void title(String title, String subtitle, int inMs, int stayMs, int outMs) {
        Title t = Title.title(MM.deserialize(title), MM.deserialize(subtitle),
                Title.Times.times(Duration.ofMillis(inMs), Duration.ofMillis(stayMs), Duration.ofMillis(outMs)));
        for (Player p : Bukkit.getOnlinePlayers()) p.showTitle(t);
    }

    // ------------------------------------------------------------------ bossbar

    private void refreshBar() {
        TagResolver emne = Placeholder.unparsed("emne", topic);
        TagResolver time = Placeholder.unparsed("time", formatTime(remaining));
        float progress = total > 0 ? Math.max(0f, Math.min(1f, (float) remaining / total)) : 0f;

        Component name;
        BossBar.Color color;
        switch (state) {
            case PAUSED -> {
                name = MM.deserialize("<white>⏸ <gray>Emne: <yellow><bold><emne></bold> <dark_gray>│ <white>PAUSET <gray>(<time>)", emne, time);
                color = BossBar.Color.WHITE;
            }
            case STARTING -> {
                name = MM.deserialize("<yellow>✦ <gray>Emne: <yellow><bold><emne></bold> <dark_gray>│ <yellow>Gør klar…", emne, time);
                color = BossBar.Color.YELLOW;
                progress = 1f;
            }
            default -> {
                name = MM.deserialize("<gold>✦ <gray>Emne: <yellow><bold><emne></bold> <dark_gray>│ <aqua>⏱ <white><time>", emne, time);
                color = progress > 0.5f ? BossBar.Color.GREEN : (progress > 0.2f ? BossBar.Color.YELLOW : BossBar.Color.RED);
            }
        }
        bar.name(name);
        bar.progress(progress);
        bar.color(color);
    }

    // ------------------------------------------------------------------ spillere

    public void handleJoin(Player p) {
        if (state == State.STARTING || state == State.RUNNING || state == State.PAUSED) {
            p.showBossBar(bar);
        }
        UUID id = p.getUniqueId();
        if (plots.isExcluded(id)) {
            toSpectator(p);
            return;
        }
        Plot plot = plots.plotOf(id, true);
        plots.ensureBuilt(plot, p.getName());
        p.teleport(plots.spawn(plot));
        setup(p);
        p.sendMessage(msg("<green>Velkommen til dit plot, <white><name></white>! <gray>Emne: <yellow><emne>",
                Placeholder.unparsed("name", p.getName()), Placeholder.unparsed("emne", topic)));
    }

    /** Sætter spillerens gamemode og grænse efter spillets tilstand. */
    private void setup(Player p) {
        if (state == State.FINISHED) {
            p.setGameMode(GameMode.ADVENTURE);
            p.setAllowFlight(true);
            plots.clearBorder(p);
            return;
        }
        Plot plot = plots.plotOf(p.getUniqueId(), true);
        p.setGameMode(GameMode.CREATIVE);
        p.setAllowFlight(true);
        plots.applyBorder(p, plot);
    }

    private void toSpectator(Player p) {
        p.setGameMode(GameMode.SPECTATOR);
        plots.clearBorder(p);
        p.teleport(plots.lobby());
    }

    public void onExcluded(Player p) {
        toSpectator(p);
        p.sendMessage(msg("<red>Du er blevet ekskluderet fra konkurrencen og er nu tilskuer."));
    }

    public void onIncluded(Player p) {
        handleJoin(p);
        p.sendMessage(msg("<green>Du er med i konkurrencen igen!"));
    }

    // ------------------------------------------------------------------ styring

    public void setTopic(String newTopic) {
        this.topic = newTopic;
        refreshBar();
    }

    public void setDuration(int seconds) {
        this.total = seconds;
        this.remaining = seconds;
        refreshBar();
    }

    public void start() {
        cancelTasks();
        state = State.STARTING;
        remaining = total;
        refreshBar();
        Bukkit.getServer().showBossBar(bar);

        for (Player p : participants()) {
            Plot pl = plots.plotOf(p.getUniqueId(), true);
            plots.ensureBuilt(pl, p.getName());
            p.teleport(plots.spawn(pl));
            setup(p);
        }
        broadcast(msg("<yellow>Rydder plots og gør klar…"));
        plots.clearDirtyPlots(this::startCountdown);
    }

    private void startCountdown() {
        if (state != State.STARTING) return;
        countdown = new BukkitRunnable() {
            int n = 5;

            @Override
            public void run() {
                if (state != State.STARTING) {
                    cancel();
                    return;
                }
                if (n == 0) {
                    cancel();
                    begin();
                    return;
                }
                title("<gradient:#ffb347:#ffe259><bold>" + n + "</bold></gradient>",
                        "<gray>Gør dig klar til at bygge!", 0, 900, 100);
                sound(Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 0.7f + (5 - n) * 0.1f);
                n--;
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    private void begin() {
        state = State.RUNNING;
        remaining = total;
        refreshBar();
        title("<gradient:#43e97b:#38f9d7><bold>BYG!</bold></gradient>",
                "<gray>Emne: <yellow>" + MM.escapeTags(topic), 0, 1800, 400);
        sound(Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1f);
        broadcast(msg("<green>Konkurrencen er i gang! <gray>Emne: <yellow><emne> <gray>│ Tid: <white><time>",
                Placeholder.unparsed("emne", topic), Placeholder.unparsed("time", formatTime(total))));

        tick = 0;
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::onTick, 10L, 10L);
    }

    public void pause() {
        if (state != State.RUNNING) return;
        state = State.PAUSED;
        refreshBar();
        sound(Sound.BLOCK_BEACON_DEACTIVATE, 1f, 1f);
        broadcast(msg("<yellow>Konkurrencen er sat på pause."));
    }

    public void resume() {
        if (state != State.PAUSED) return;
        state = State.RUNNING;
        refreshBar();
        sound(Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.2f);
        broadcast(msg("<green>Konkurrencen fortsætter!"));
    }

    public void stop(String by) {
        cancelTasks();
        state = State.IDLE;
        remaining = total;
        Bukkit.getServer().hideBossBar(bar);
        sound(Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        broadcast(msg("<red>Konkurrencen blev stoppet af <white><by></white>.", Placeholder.unparsed("by", by)));
    }

    private void finish() {
        cancelTasks();
        state = State.FINISHED;
        remaining = 0;
        Bukkit.getServer().hideBossBar(bar);

        title("<gradient:#ff5e62:#ff9966><bold>TIDEN ER GÅET!</bold></gradient>",
                "<gray>Pennene ned - godt bygget!", 0, 3000, 800);
        sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        sound(Sound.ENTITY_ENDER_DRAGON_GROWL, 0.3f, 1.2f);

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!plots.isExcluded(p.getUniqueId())) setup(p);
        }
        broadcast(msg("<gold>Tiden er gået! <gray>Gå rundt og se de andres byggerier med <white>/byg besog <spiller></white>."));
        launchFireworks();
    }

    private void launchFireworks() {
        World w = plots.world();
        List<Plot> list = new ArrayList<>(plots.assignedPlots());
        for (int i = 0; i < 3; i++) {
            final int round = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Plot p : list) {
                    Location loc = new Location(w, p.centerX(), plots.floorY() + 3, p.centerZ());
                    if (!w.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) continue;
                    w.spawn(loc, Firework.class, fw -> {
                        FireworkMeta meta = fw.getFireworkMeta();
                        meta.addEffect(FireworkEffect.builder()
                                .with(random.nextBoolean() ? FireworkEffect.Type.BALL_LARGE : FireworkEffect.Type.STAR)
                                .withColor(randomColor(), randomColor())
                                .withFade(randomColor())
                                .trail(true)
                                .flicker(true)
                                .build());
                        meta.setPower(1 + random.nextInt(2));
                        fw.setFireworkMeta(meta);
                    });
                }
            }, round * 20L);
        }
    }

    private Color randomColor() {
        return Color.fromRGB(random.nextInt(256), random.nextInt(256), random.nextInt(256));
    }

    // ------------------------------------------------------------------ tick

    private void onTick() {
        tick++;
        World w = plots.world();
        w.setTime(6000);
        if (w.hasStorm()) w.setStorm(false);

        ambient(w);
        if (tick % 2 == 0 && state == State.RUNNING) second();
    }

    /** Små partikler på hjørnesøjlerne - kun synlige for plottets ejer. */
    private void ambient(World w) {
        if (state != State.RUNNING && state != State.PAUSED) return;
        double y = plots.floorY() + 4.4;
        for (Player p : participants()) {
            if (!p.getWorld().equals(w)) continue;
            Plot pl = plots.plotOf(p.getUniqueId(), false);
            if (pl == null) continue;
            double[][] c = {
                    {pl.minX() + 0.5, pl.minZ() + 0.5}, {pl.maxX() + 0.5, pl.minZ() + 0.5},
                    {pl.minX() + 0.5, pl.maxZ() + 0.5}, {pl.maxX() + 0.5, pl.maxZ() + 0.5}};
            for (double[] xz : c) {
                p.spawnParticle(Particle.END_ROD, xz[0], y, xz[1], 1, 0.15, 0.3, 0.15, 0.01);
            }
        }
    }

    private void second() {
        remaining--;
        refreshBar();

        if (remaining <= 0) {
            finish();
            return;
        }

        if (remaining == 300 || remaining == 60 || remaining == 30 || remaining == 10) {
            broadcast(msg("<yellow>⏱ Der er <white><time></white> tilbage!",
                    Placeholder.unparsed("time", formatTime(remaining))));
            sound(Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1f);
        }
        if (remaining <= 5) {
            title("<red><bold>" + remaining + "</bold></red>", "", 0, 900, 100);
            sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.5f);
        }
    }

    // ------------------------------------------------------------------ oprydning

    private void cancelTasks() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        if (countdown != null) {
            countdown.cancel();
            countdown = null;
        }
    }

    public void shutdown() {
        cancelTasks();
        Bukkit.getServer().hideBossBar(bar);
    }
}
