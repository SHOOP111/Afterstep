package dev.afterstep;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

final class HuntCommand implements TabExecutor {
    private static final String ADMIN = "afterstep.admin";
    private static final List<String> TARGETED = List.of("start", "stop", "status", "memory", "insights");
    private final AfterstepPlugin plugin;

    HuntCommand(AfterstepPlugin plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        boolean admin = sender.hasPermission(ADMIN);
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help")) {
            if (sender instanceof Player) {
                String start = admin || sender.hasPermission("afterstep.play") ? "start | " : "";
                tell(sender, "/afterstep " + start + "stop | status | memory | insights\n/afterstep on | off | forget confirm");
            }
            if (admin) tell(sender, "/afterstep start | stop | status | memory | insights [player]\n/afterstep list | stopall | reload");
            if (!admin && !(sender instanceof Player)) tell(sender, "Administrator permission required.");
            return true;
        }
        if (sub.equals("list") || sub.equals("reload") || sub.equals("stopall")) {
            if (!admin) return tell(sender, "Administrator permission required.");
            if (args.length != 1) return tell(sender, "Use /afterstep " + sub + " without arguments.");
            if (sub.equals("reload")) return tell(sender, plugin.refresh());
            if (sub.equals("stopall")) return tell(sender, "Hunts ended · " + plugin.endAll());
            var hunts = plugin.active().stream().filter(h -> visible(sender, h.player())).toList();
            if (hunts.isEmpty()) return tell(sender, "No active hunts.");
            for (Hunt hunt : hunts) tell(sender, hunt.status());
            return true;
        }
        if (!TARGETED.contains(sub)) {
            if (!(sender instanceof Player self)) return tell(sender, "Use /afterstep help for server commands.");
            if (sub.equals("forget")) {
                if (args.length != 2 || !args[1].equalsIgnoreCase("confirm")) {
                    return tell(self, "To stop your hunt and erase your learned profile, use /afterstep forget confirm.");
                }
                plugin.forget(self);
                return tell(self, "Your hunter's memory is cleared.");
            }
            if ((sub.equals("on") || sub.equals("off")) && args.length == 1) {
                plugin.optOut(self, sub.equals("off"));
                return tell(self, sub.equals("off") ? "Hunts disabled for you." : "You can be hunted again.");
            }
            return tell(self, "Use /afterstep help for commands.");
        }
        if (args.length > 2) return tell(sender, "Use /afterstep " + sub + " [player].");
        Player target;
        if (args.length == 2) {
            if (!admin) return tell(sender, "Only administrators can select another player.");
            target = plugin.getServer().getPlayerExact(args[1]);
            if (target == null || !visible(sender, target)) return tell(sender, "That player is offline.");
        } else if (sender instanceof Player self) {
            target = self;
        } else return tell(sender, "Supply an online player name.");
        if (sub.equals("start") && !admin && !sender.hasPermission("afterstep.play")) {
            return tell(sender, "You cannot start a hunt here.");
        }
        return switch (sub) {
            case "start" -> tell(sender, plugin.start(target));
            case "stop" -> tell(sender, plugin.stop(target) ? "Hunt stopped." : "No active hunt.");
            case "memory" -> tell(sender, plugin.memory(target));
            case "insights" -> tell(sender, plugin.insights(target));
            case "status" -> tell(sender, plugin.status(target));
            default -> false;
        };
    }

    private boolean visible(CommandSender sender, Player player) {
        return !(sender instanceof Player self) || self == player || self.canSee(player);
    }

    private boolean tell(CommandSender sender, String message) {
        sender.sendMessage(Component.text("Afterstep  ", NamedTextColor.DARK_RED)
                .append(Component.text(message, NamedTextColor.GRAY)));
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        boolean admin = sender.hasPermission(ADMIN);
        var choices = new ArrayList<String>();
        if (args.length == 1) {
            choices.add("help");
            if (admin || sender instanceof Player) choices.addAll(List.of("stop", "status", "memory", "insights"));
            if (sender instanceof Player) choices.addAll(List.of("on", "off", "forget"));
            if (admin || sender.hasPermission("afterstep.play")) choices.add("start");
            if (admin) choices.addAll(List.of("list", "stopall", "reload"));
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("forget") && sender instanceof Player) choices.add("confirm");
            else if (admin && TARGETED.contains(sub)) {
                for (Player p : plugin.getServer().getOnlinePlayers()) {
                    if (visible(sender, p)) choices.add(p.getName());
                }
            }
        } else return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
