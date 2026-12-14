package tr.cfdefter;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * CF Defteri: sohbetteki coinflip sonuçlarını okur, kâr/zarar ve seri tutar.
 * Sadece okur ve ekranda gösterir; sunucuya hiçbir şey göndermez.
 */
public class CfDefter implements ClientModInitializer {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss");

    // ayarlar (config/cfdefter.txt)
    private static boolean enabled = true;
    private static boolean capture = true;
    private static long limit = 0;
    private static int seriLimit = 0;
    private static String winRx = "kazandin|you won|you win";
    private static String loseRx = "kaybettin|you lost|you lose";
    private static String amountRx = "(\\d[\\d.,]*)\\s*([kmb])?(?![a-z])";
    private static Pattern winP = Pattern.compile(winRx);
    private static Pattern loseP = Pattern.compile(loseRx);
    private static Pattern amountP = Pattern.compile(amountRx);

    // toplam istatistik (config/cfdefter-data.txt)
    private static int wins, losses, streak, bestWin, worstLose;
    private static long net;
    // bu oturum
    private static int sWins, sLosses;
    private static long sNet;

    @Override
    public void onInitializeClient() {
        loadConfig();
        loadData();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> handle(message.getString(), overlay, true));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("cf")
                        .executes(c -> {
                            status(c.getSource());
                            return 1;
                        })
                        .then(ClientCommandManager.literal("sifirla")
                                .executes(c -> {
                                    wins = 0;
                                    losses = 0;
                                    streak = 0;
                                    bestWin = 0;
                                    worstLose = 0;
                                    net = 0;
                                    sWins = 0;
                                    sLosses = 0;
                                    sNet = 0;
                                    saveData();
                                    msg(c.getSource(), "İstatistikler sıfırlandı.");
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("limit")
                                .then(ClientCommandManager.argument("miktar", LongArgumentType.longArg(0))
                                        .executes(c -> {
                                            limit = LongArgumentType.getLong(c, "miktar");
                                            saveConfig();
                                            msg(c.getSource(), limit == 0 ? "Zarar sınırı kapalı." : "Zarar sınırı: -" + fmt(limit) + " (oturum)");
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("seri")
                                .then(ClientCommandManager.argument("adet", IntegerArgumentType.integer(0, 50))
                                        .executes(c -> {
                                            seriLimit = IntegerArgumentType.getInteger(c, "adet");
                                            saveConfig();
                                            msg(c.getSource(), seriLimit == 0 ? "Kayıp serisi uyarısı kapalı." : seriLimit + " üst üste kayıpta uyarı verilecek.");
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("kayit")
                                .then(ClientCommandManager.literal("ac")
                                        .executes(c -> {
                                            capture = true;
                                            saveConfig();
                                            msg(c.getSource(), "Sohbet kaydı AÇIK (config/cfdefter-chat.txt)");
                                            return 1;
                                        }))
                                .then(ClientCommandManager.literal("kapa")
                                        .executes(c -> {
                                            capture = false;
                                            saveConfig();
                                            msg(c.getSource(), "Sohbet kaydı KAPALI");
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("ac")
                                .executes(c -> {
                                    enabled = true;
                                    saveConfig();
                                    msg(c.getSource(), "CF Defteri AÇIK");
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("kapa")
                                .executes(c -> {
                                    enabled = false;
                                    saveConfig();
                                    msg(c.getSource(), "CF Defteri KAPALI");
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("test")
                                .then(ClientCommandManager.argument("metin", StringArgumentType.greedyString())
                                        .executes(c -> {
                                            String t = StringArgumentType.getString(c, "metin");
                                            boolean ok = handle(t, false, false);
                                            if (!ok) msg(c.getSource(), "Bu metin kazanç/kayıp olarak tanınmadı.");
                                            return 1;
                                        })))));
    }

    // ---------- mesaj işleme ----------

    /** @return metin bir coinflip sonucu olarak tanındıysa true */
    private static boolean handle(String raw, boolean overlay, boolean fromChat) {
        if (fromChat && capture) {
            appendFile("cfdefter-chat.txt", "[" + LocalDateTime.now().format(FMT) + "]"
                    + (overlay ? " [actionbar] " : " ") + raw.replace('\n', ' '));
        }
        if (!enabled) return false;

        String t = norm(raw);
        boolean win = winP.matcher(t).find();
        boolean lose = !win && loseP.matcher(t).find();
        if (!win && !lose) return false;

        long amt = parseAmount(t);
        if (win) {
            wins++;
            sWins++;
            net += amt;
            sNet += amt;
            streak = streak > 0 ? streak + 1 : 1;
            if (streak > bestWin) bestWin = streak;
        } else {
            losses++;
            sLosses++;
            net -= amt;
            sNet -= amt;
            streak = streak < 0 ? streak - 1 : -1;
            if (-streak > worstLose) worstLose = -streak;
        }
        saveData();

        String seri = streak > 0 ? streak + " galibiyet" : (-streak) + " mağlubiyet";
        String line = (win ? "KAZANDIN +" : "KAYBETTİN -") + fmt(amt)
                + " · Seri: " + seri
                + " · Oturum: " + signed(sNet)
                + " · Toplam: " + signed(net);
        local(line, win ? Formatting.GREEN : Formatting.RED);

        if (limit > 0 && sNet <= -limit) {
            local("ZARAR SINIRI AŞILDI: oturum " + signed(sNet) + ". Bir mola ver!", Formatting.DARK_RED);
        }
        if (seriLimit > 0 && streak <= -seriLimit) {
            local(seriLimit + " ya da daha fazla üst üste kayıp. Bir mola ver!", Formatting.DARK_RED);
        }
        return true;
    }

    private static long parseAmount(String t) {
        Matcher m = amountP.matcher(t);
        if (!m.find()) return 0;
        String num = m.group(1);
        String suf = (m.groupCount() >= 2 && m.group(2) != null) ? m.group(2) : "";
        double v;
        try {
            if (!suf.isEmpty()) v = Double.parseDouble(num.replace(',', '.'));
            else v = Double.parseDouble(num.replace(".", "").replace(",", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
        switch (suf) {
            case "k":
                v *= 1e3;
                break;
            case "m":
                v *= 1e6;
                break;
            case "b":
                v *= 1e9;
                break;
            default:
                break;
        }
        return Math.round(v);
    }

    // ---------- biçim ----------

    private static String trim(double d) {
        String s = String.format(Locale.ROOT, "%.2f", d);
        if (s.contains(".")) {
            s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return s;
    }

    private static String fmt(long v) {
        long a = Math.abs(v);
        if (a >= 1_000_000_000L) return trim(a / 1e9) + "B";
        if (a >= 1_000_000L) return trim(a / 1e6) + "M";
        if (a >= 1_000L) return trim(a / 1e3) + "K";
        return String.valueOf(a);
    }

    private static String signed(long v) {
        return (v >= 0 ? "+" : "-") + fmt(v);
    }

    // Sunucu küçük büyük harf (ꜱᴏɴᴜᴄ gibi) kullanırsa normal harfe çevirir
    private static final String SC_FROM = "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D\u0274\u1D0F\u1D18\u01EB\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21\u028F\u1D22";
    private static final String SC_TO = "abcdefghijklmnopqrstuvwyz";

    private static String norm(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        n = n.toLowerCase(Locale.ROOT).replace('ı', 'i');
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            int k = SC_FROM.indexOf(c);
            b.append(k >= 0 ? SC_TO.charAt(k) : c);
        }
        return b.toString();
    }

    // ---------- ekran ----------

    private static void local(String text, Formatting color) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.inGameHud == null) return;
        mc.inGameHud.getChatHud().addMessage(Text.literal("[CF] " + text).formatted(color));
    }

    private static void msg(FabricClientCommandSource s, String text) {
        s.sendFeedback(Text.literal(text));
    }

    private static void status(FabricClientCommandSource s) {
        int total = wins + losses;
        int sTotal = sWins + sLosses;
        msg(s, "CF Defteri " + (enabled ? "AÇIK" : "KAPALI"));
        msg(s, "Bu oturum: " + sWins + " galibiyet / " + sLosses + " mağlubiyet · net " + signed(sNet)
                + (sTotal > 0 ? " · %" + Math.round(100.0 * sWins / sTotal) : ""));
        msg(s, "Toplam: " + wins + " galibiyet / " + losses + " mağlubiyet · net " + signed(net)
                + (total > 0 ? " · %" + Math.round(100.0 * wins / total) : ""));
        msg(s, "Şu anki seri: " + (streak > 0 ? streak + " galibiyet" : streak < 0 ? (-streak) + " mağlubiyet" : "yok")
                + " · en uzun galibiyet: " + bestWin + " · en uzun mağlubiyet: " + worstLose);
        msg(s, "Zarar sınırı: " + (limit == 0 ? "kapalı" : "-" + fmt(limit))
                + " · kayıp serisi uyarısı: " + (seriLimit == 0 ? "kapalı" : seriLimit));
        msg(s, "/cf limit <miktar>, /cf seri <adet>, /cf sifirla, /cf kayit ac|kapa, /cf test <metin>");
    }

    // ---------- dosyalar ----------

    private static Path dir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    private static void appendFile(String name, String line) {
        try {
            Files.writeString(dir().resolve(name), line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    private static void loadConfig() {
        try {
            Path p = dir().resolve("cfdefter.txt");
            if (!Files.exists(p)) {
                saveConfig();
                return;
            }
            for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                int i = l.indexOf('=');
                if (i < 0) continue;
                String k = l.substring(0, i).trim();
                String v = l.substring(i + 1).trim();
                try {
                    switch (k) {
                        case "enabled":
                            enabled = !v.equals("false");
                            break;
                        case "capture":
                            capture = !v.equals("false");
                            break;
                        case "limit":
                            limit = Math.max(0, Long.parseLong(v));
                            break;
                        case "streak":
                            seriLimit = Math.max(0, Integer.parseInt(v));
                            break;
                        case "win":
                            winRx = v;
                            break;
                        case "lose":
                            loseRx = v;
                            break;
                        case "amount":
                            amountRx = v;
                            break;
                        default:
                            break;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            try {
                winP = Pattern.compile(winRx);
                loseP = Pattern.compile(loseRx);
                amountP = Pattern.compile(amountRx);
            } catch (PatternSyntaxException e) {
                winP = Pattern.compile("kazandin|you won|you win");
                loseP = Pattern.compile("kaybettin|you lost|you lose");
                amountP = Pattern.compile("(\\d[\\d.,]*)\\s*([kmb])?(?![a-z])");
            }
        } catch (IOException ignored) {
        }
    }

    private static void saveConfig() {
        try {
            String txt = "enabled=" + enabled + "\ncapture=" + capture + "\nlimit=" + limit + "\nstreak=" + seriLimit
                    + "\nwin=" + winRx + "\nlose=" + loseRx + "\namount=" + amountRx + "\n";
            Files.writeString(dir().resolve("cfdefter.txt"), txt, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private static void loadData() {
        try {
            Path p = dir().resolve("cfdefter-data.txt");
            if (!Files.exists(p)) return;
            for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                int i = l.indexOf('=');
                if (i < 0) continue;
                String k = l.substring(0, i).trim();
                String v = l.substring(i + 1).trim();
                try {
                    switch (k) {
                        case "wins":
                            wins = Integer.parseInt(v);
                            break;
                        case "losses":
                            losses = Integer.parseInt(v);
                            break;
                        case "streak":
                            streak = Integer.parseInt(v);
                            break;
                        case "bestWin":
                            bestWin = Integer.parseInt(v);
                            break;
                        case "worstLose":
                            worstLose = Integer.parseInt(v);
                            break;
                        case "net":
                            net = Long.parseLong(v);
                            break;
                        default:
                            break;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static void saveData() {
        try {
            String txt = "wins=" + wins + "\nlosses=" + losses + "\nstreak=" + streak + "\nbestWin=" + bestWin
                    + "\nworstLose=" + worstLose + "\nnet=" + net + "\n";
            Files.writeString(dir().resolve("cfdefter-data.txt"), txt, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }
}
