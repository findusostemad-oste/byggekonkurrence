package dk.byg;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class ByggCommand implements TabExecutor {

    private static final List<String> ADMIN = List.of("start", "stop", "emne", "tid", "pause", "resume", "exclude", "include");
    private static final List<String> USER = List.of("besog", "hjem");

    private final GameManager game;
    private final PlotManager plots;

    public ByggCommand(GameManager game, PlotManager plots) {
        this.game = game;
        this.plots = plots;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) {
            help(s);
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);

        if (ADMIN.contains(sub) && !s.hasPermission("byg.admin")) {
            s.sendMessage(GameManager.msg("<red>Du har ikke adgang til den kommando."));
            return true;
        }
        if (USER.contains(sub) && !s.hasPermission("byg.use")) {
            s.sendMessage(GameManager.msg("<red>Du har ikke adgang til den kommando."));
            return true;
        }

        switch (sub) {
            case "start" -> start(s);
            case "stop" -> stop(s);
            case "emne" -> emne(s, a);
            case "tid" -> tid(s, a);
            case "pause" -> pause(s);
            case "resume" -> resume(s);
            case "exclude" -> exclude(s, a, true);
            case "include" -> exclude(s, a, false);
            case "besog", "besøg" -> besog(s, a);
            case "hjem" -> hjem(s);
            default -> help(s);
        }
        return true;
    }

    // ------------------------------------------------------------------ underkommandoer

    private void start(CommandSender s) {
        GameManager.State st = game.state();
        if (st == GameManager.State.STARTING || st == GameManager.State.RUNNING || st == GameManager.State.PAUSED) {
            err(s, "Konkurrencen er allerede i gang. Brug /byg stop først.");
            return;
        }
        if (game.participants().isEmpty()) {
            err(s, "Der er ingen spillere med i konkurrencen.");
            return;
        }
        game.start();
    }

    private void stop(CommandSender s) {
        GameManager.State st = game.state();
        if (st == GameManager.State.IDLE || st == GameManager.State.FINISHED) {
            err(s, "Der kører ingen konkurrence.");
            return;
        }
        game.stop(s.getName());
    }

    private void emne(CommandSender s, String[] a) {
        if (a.length < 2) {
            s.sendMessage(GameManager.msg("<gray>Nuværende emne: <yellow><emne>",
                    Placeholder.unparsed("emne", game.topic())));
            s.sendMessage(GameManager.msg("<gray>Brug: <white>/byg emne <emne>"));
            return;
        }
        String topic = String.join(" ", Arrays.copyOfRange(a, 1, a.length)).trim();
        if (topic.length() > 40) topic = topic.substring(0, 40);
        game.setTopic(topic);
        Bukkit.getServer().sendMessage(GameManager.msg("<white><by></white> <gray>satte emnet til: <yellow><bold><emne></bold>",
                Placeholder.unparsed("by", s.getName()), Placeholder.unparsed("emne", topic)));
    }

    private void tid(CommandSender s, String[] a) {
        if (a.length < 2) {
            s.sendMessage(GameManager.msg("<gray>Nuværende varighed: <white><t>",
                    Placeholder.unparsed("t", GameManager.formatTime(game.totalSeconds()))));
            s.sendMessage(GameManager.msg("<gray>Brug: <white>/byg tid <minutter></white> <gray>(fx 10, 30, 60, 1t, 90s)"));
            return;
        }
        GameManager.State st = game.state();
        if (st == GameManager.State.STARTING || st == GameManager.State.RUNNING || st == GameManager.State.PAUSED) {
            err(s, "Du kan kun ændre tiden før konkurrencen starter.");
            return;
        }
        int seconds;
        try {
            seconds = parseSeconds(a[1]);
        } catch (NumberFormatException ex) {
            err(s, "Ugyldig tid. Eksempler: 10, 30, 60, 1t, 90s");
            return;
        }
        if (seconds < 10 || seconds > 24 * 3600) {
            err(s, "Tiden skal være mellem 10 sekunder og 24 timer.");
            return;
        }
        game.setDuration(seconds);
        Bukkit.getServer().sendMessage(GameManager.msg("<gray>Varighed sat til <white><t></white>.",
                Placeholder.unparsed("t", GameManager.formatTime(seconds))));
    }

    private static int parseSeconds(String in) {
        String s = in.toLowerCase(Locale.ROOT).trim().replace(',', '.');
        double mult = 60; // standard: minutter
        if (s.endsWith("min")) {
            s = s.substring(0, s.length() - 3);
        } else if (s.endsWith("sek")) {
            mult = 1;
            s = s.substring(0, s.length() - 3);
        } else if (s.endsWith("s")) {
            mult = 1;
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("m")) {
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("t") || s.endsWith("h")) {
            mult = 3600;
            s = s.substring(0, s.length() - 1);
        }
        return (int) Math.round(Double.parseDouble(s.trim()) * mult);
    }

    private void pause(CommandSender s) {
        if (game.state() != GameManager.State.RUNNING) {
            err(s, "Konkurrencen kører ikke.");
            return;
        }
        game.pause();
    }

    private void resume(CommandSender s) {
        if (game.state() != GameManager.State.PAUSED) {
            err(s, "Konkurrencen er ikke på pause.");
            return;
        }
        game.resume();
    }

    private void exclude(CommandSender s, String[] a, boolean exclude) {
        if (a.length < 2) {
            err(s, "Brug: /byg " + (exclude ? "exclude" : "include") + " <spiller>");
            return;
        }
        OfflinePlayer t = Bukkit.getPlayerExact(a[1]);
        if (t == null) t = Bukkit.getOfflinePlayerIfCached(a[1]);
        if (t == null) {
            err(s, "Kender ikke spilleren '" + a[1] + "'.");
            return;
        }
        UUID id = t.getUniqueId();
        String name = t.getName() != null ? t.getName() : a[1];

        if (plots.isExcluded(id) == exclude) {
            err(s, name + (exclude ? " er allerede ekskluderet." : " er allerede med i konkurrencen."));
            return;
        }
        plots.setExcluded(id, exclude);

        Player online = t.getPlayer();
        if (online != null) {
            if (exclude) game.onExcluded(online);
            else game.onIncluded(online);
        }
        s.sendMessage(GameManager.msg(exclude
                        ? "<yellow><n></yellow> <gray>er nu <red>ekskluderet</red>."
                        : "<yellow><n></yellow> <gray>er nu <green>inkluderet</green>.",
                Placeholder.unparsed("n", name)));
    }

    private void besog(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) {
            err(s, "Kun spillere kan bruge den kommando.");
            return;
        }
        if (game.state() != GameManager.State.FINISHED && !p.hasPermission("byg.bypass")) {
            err(s, "Du kan først besøge andre plots når konkurrencen er slut.");
            return;
        }
        if (a.length < 2) {
            err(s, "Brug: /byg besog <spiller>");
            return;
        }
        OfflinePlayer t = Bukkit.getPlayerExact(a[1]);
        if (t == null) t = Bukkit.getOfflinePlayerIfCached(a[1]);
        Plot plot = t == null ? null : plots.plotOf(t.getUniqueId(), false);
        if (plot == null) {
            err(s, "Den spiller har intet plot.");
            return;
        }
        p.teleport(plots.spawn(plot));
        s.sendMessage(GameManager.msg("<gray>Du besøger <white><n></white>s plot.",
                Placeholder.unparsed("n", t.getName() != null ? t.getName() : a[1])));
    }

    private void hjem(CommandSender s) {
        if (!(s instanceof Player p)) {
            err(s, "Kun spillere kan bruge den kommando.");
            return;
        }
        if (plots.isExcluded(p.getUniqueId())) {
            err(s, "Du er ekskluderet og har intet plot.");
            return;
        }
        Plot plot = plots.plotOf(p.getUniqueId(), false);
        if (plot == null) {
            err(s, "Du har intet plot endnu.");
            return;
        }
        p.teleport(plots.spawn(plot));
    }

    private void help(CommandSender s) {
        s.sendMessage(GameManager.msg("<gray>Kommandoer:"));
        if (s.hasPermission("byg.admin")) {
            s.sendMessage(GameManager.msg("<white>/byg start <gray>- start konkurrencen"));
            s.sendMessage(GameManager.msg("<white>/byg stop <gray>- stop konkurrencen"));
            s.sendMessage(GameManager.msg("<white>/byg emne <emne> <gray>- sæt emnet (vises i bossbar)"));
            s.sendMessage(GameManager.msg("<white>/byg tid <minutter> <gray>- sæt varighed (10, 30, 60, 1t ...)"));
            s.sendMessage(GameManager.msg("<white>/byg pause <gray>/ <white>resume <gray>- pause / fortsæt"));
            s.sendMessage(GameManager.msg("<white>/byg exclude <spiller> <gray>- ekskluder spiller"));
            s.sendMessage(GameManager.msg("<white>/byg include <spiller> <gray>- inkluder spiller igen"));
        }
        s.sendMessage(GameManager.msg("<white>/byg hjem <gray>- tilbage til dit plot"));
        s.sendMessage(GameManager.msg("<white>/byg besog <spiller> <gray>- besøg et plot (efter konkurrencen)"));
    }

    private void err(CommandSender s, String text) {
        s.sendMessage(GameManager.msg("<red><t>", Placeholder.unparsed("t", text)));
    }

    // ------------------------------------------------------------------ tab

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            if (s.hasPermission("byg.admin")) out.addAll(ADMIN);
            if (s.hasPermission("byg.use")) out.addAll(USER);
            return filter(out, a[0]);
        }
        if (a.length == 2) {
            switch (a[0].toLowerCase(Locale.ROOT)) {
                case "tid" -> out.addAll(List.of("10", "30", "60", "1t"));
                case "emne" -> out.addAll(List.of("Jul", "Slot", "Dyr", "By", "Fremtid"));
                case "exclude", "include", "besog", "besøg" -> {
                    for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
                }
                default -> {
                }
            }
            return filter(out, a[1]);
        }
        return out;
    }

    private static List<String> filter(List<String> list, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> res = new ArrayList<>();
        for (String x : list) {
            if (x.toLowerCase(Locale.ROOT).startsWith(p)) res.add(x);
        }
        return res;
    }
}
