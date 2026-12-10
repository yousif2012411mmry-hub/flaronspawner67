package net.flaronmc.spawner;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.SpawnerSpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class FlaronSpawner extends JavaPlugin implements Listener {

    /* ============ الإعدادات (عدّلها من هنا) ============ */
    static final String PFX = "§6[Spawner] §r";
    static final int MAX_STACK = 500;            // أقصى عدد سبونرات بالستاك
    static final int INTERVAL_SEC = 15;          // كل كم ثانية يصير إنتاج
    static final int MOBS_PER_CYCLE = 2;         // مخلوقات لكل سبونر بكل دورة
    static final int BASE_CAPACITY = 1000;       // أقل سعة تخزين (عدد أغراض)
    static final int CAPACITY_PER_SPAWNER = 200; // سعة إضافية لكل سبونر
    static final long XP_CAP = 2_000_000L;

    /* ============ أنواع السبونرات واللوت ============ */
    record Drop(Material mat, int min, int max, double chance) { }

    enum Kind {
        PIG("Pig", EntityType.PIG, Material.PIG_SPAWN_EGG, 1, 3,
            new Drop(Material.PORKCHOP, 1, 3, 1.0)),
        COW("Cow", EntityType.COW, Material.COW_SPAWN_EGG, 1, 3,
            new Drop(Material.BEEF, 1, 3, 1.0), new Drop(Material.LEATHER, 0, 2, 1.0)),
        ZOMBIE("Zombie", EntityType.ZOMBIE, Material.ZOMBIE_HEAD, 5, 5,
            new Drop(Material.ROTTEN_FLESH, 0, 2, 1.0), new Drop(Material.IRON_INGOT, 1, 1, 0.025),
            new Drop(Material.CARROT, 1, 1, 0.025), new Drop(Material.POTATO, 1, 1, 0.025)),
        SKELETON("Skeleton", EntityType.SKELETON, Material.SKELETON_SKULL, 5, 5,
            new Drop(Material.BONE, 0, 2, 1.0), new Drop(Material.ARROW, 0, 2, 1.0)),
        BLAZE("Blaze", EntityType.BLAZE, Material.BLAZE_SPAWN_EGG, 10, 10,
            new Drop(Material.BLAZE_ROD, 0, 1, 1.0)),
        IRON_GOLEM("Iron Golem", EntityType.IRON_GOLEM, Material.IRON_GOLEM_SPAWN_EGG, 0, 0,
            new Drop(Material.IRON_INGOT, 3, 5, 1.0), new Drop(Material.POPPY, 0, 2, 1.0));

        final String label;
        final EntityType type;
        final Material head;
        final int xpMin, xpMax;
        final List<Drop> drops;

        Kind(String label, EntityType type, Material head, int xpMin, int xpMax, Drop... drops) {
            this.label = label; this.type = type; this.head = head;
            this.xpMin = xpMin; this.xpMax = xpMax; this.drops = List.of(drops);
        }

        static Kind of(EntityType t) {
            for (Kind k : values()) if (k.type == t) return k;
            return null;
        }

        static Kind find(String s) {
            String k = s.toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
            for (Kind x : values()) if (x.name().toLowerCase(Locale.ROOT).replace("_", "").equals(k)) return x;
            return null;
        }
    }

    /** أسعار البيع (من الدفتر) */
    static final Map<Material, Double> SELL = new EnumMap<>(Material.class);
    static {
        SELL.put(Material.PORKCHOP, 1.0);
        SELL.put(Material.BEEF, 1.0);
        SELL.put(Material.LEATHER, 1.0);
        SELL.put(Material.ROTTEN_FLESH, 1.0);
        SELL.put(Material.IRON_INGOT, 4.0);
        SELL.put(Material.CARROT, 5.0);
        SELL.put(Material.POTATO, 8.0);
        SELL.put(Material.BONE, 1.0);
        SELL.put(Material.ARROW, 1.0);
        SELL.put(Material.BLAZE_ROD, 3.0);
        SELL.put(Material.POPPY, 1.0);
    }

    /* ============ بيانات السبونر ============ */
    static final class Data {
        final String world;
        final int x, y, z;
        final Kind kind;
        int count = 1;
        long xp = 0;
        final Map<Material, Integer> loot = new EnumMap<>(Material.class);

        Data(String world, int x, int y, int z, Kind kind) {
            this.world = world; this.x = x; this.y = y; this.z = z; this.kind = kind;
        }
        String key() { return world + ";" + x + ";" + y + ";" + z; }
        int total() {
            int t = 0;
            for (int v : loot.values()) t += v;
            return t;
        }
        int capacity() { return Math.max(BASE_CAPACITY, CAPACITY_PER_SPAWNER * count); }
        double value() {
            double v = 0;
            for (Map.Entry<Material, Integer> e : loot.entrySet())
                v += SELL.getOrDefault(e.getKey(), 0.0) * e.getValue();
            return round2(v);
        }
    }

    private final Map<String, Data> spawners = new HashMap<>();
    private File dataFile;

    /* ============ holders ============ */
    static final class MainH implements InventoryHolder {
        Inventory inv; final Data d;
        MainH(Data d) { this.d = d; }
        @Override public Inventory getInventory() { return inv; }
    }
    static final class LootH implements InventoryHolder {
        Inventory inv; final Data d;
        final Map<Integer, ItemStack> shown = new HashMap<>();
        LootH(Data d) { this.d = d; }
        @Override public Inventory getInventory() { return inv; }
    }

    /* ============ lifecycle ============ */
    @Override public void onEnable() {
        getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "spawners.yml");
        loadData();
        getServer().getPluginManager().registerEvents(this, this);
        long period = INTERVAL_SEC * 20L;
        Bukkit.getScheduler().runTaskTimer(this, this::tick, period, period);
        Bukkit.getScheduler().runTaskTimer(this, this::saveData, 6000L, 6000L);
        getLogger().info("Loaded " + spawners.size() + " stacked spawners.");
    }

    @Override public void onDisable() { saveData(); }

    private void loadData() {
        if (!dataFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        for (String k : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s == null) continue;
            Kind kind;
            try { kind = Kind.valueOf(s.getString("kind", "")); } catch (IllegalArgumentException ex) { continue; }
            Data d = new Data(s.getString("world", ""), s.getInt("x"), s.getInt("y"), s.getInt("z"), kind);
            d.count = Math.max(1, Math.min(MAX_STACK, s.getInt("count", 1)));
            d.xp = s.getLong("xp", 0);
            ConfigurationSection l = s.getConfigurationSection("loot");
            if (l != null) {
                for (String mk : l.getKeys(false)) {
                    Material m = Material.matchMaterial(mk);
                    int amt = l.getInt(mk);
                    if (m != null && amt > 0) d.loot.put(m, amt);
                }
            }
            spawners.put(d.key(), d);
        }
    }

    private void saveData() {
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Data d : spawners.values()) {
            String p = "s" + (i++);
            y.set(p + ".world", d.world);
            y.set(p + ".x", d.x);
            y.set(p + ".y", d.y);
            y.set(p + ".z", d.z);
            y.set(p + ".kind", d.kind.name());
            y.set(p + ".count", d.count);
            y.set(p + ".xp", d.xp);
            for (Map.Entry<Material, Integer> e : d.loot.entrySet())
                y.set(p + ".loot." + e.getKey().name(), e.getValue());
        }
        try { y.save(dataFile); } catch (IOException ex) { getLogger().warning("Could not save spawners.yml: " + ex.getMessage()); }
    }

    /* ============ الإنتاج ============ */
    private void tick() {
        Iterator<Data> it = spawners.values().iterator();
        while (it.hasNext()) {
            Data d = it.next();
            World w = Bukkit.getWorld(d.world);
            if (w == null) continue;
            if (!w.isChunkLoaded(d.x >> 4, d.z >> 4)) continue;
            if (w.getBlockAt(d.x, d.y, d.z).getType() != Material.SPAWNER) { it.remove(); continue; }
            produce(d);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            InventoryHolder h = p.getOpenInventory().getTopInventory().getHolder();
            if (h instanceof MainH m) refreshMain(m);
            else if (h instanceof LootH l) refreshLoot(l);
        }
    }

    private void produce(Data d) {
        int mobs = d.count * MOBS_PER_CYCLE;
        int cap = d.capacity();
        if (d.total() >= cap) return;
        for (Drop dr : d.kind.drops) {
            long amt = rollDrop(dr, mobs);
            long room = cap - d.total();
            if (room <= 0) break;
            amt = Math.min(amt, room);
            if (amt > 0) d.loot.merge(dr.mat(), (int) amt, Integer::sum);
        }
        d.xp = Math.min(XP_CAP, d.xp + rollXp(d.kind, mobs));
    }

    private static long rollDrop(Drop dr, int mobs) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (mobs <= 40) {
            long t = 0;
            for (int i = 0; i < mobs; i++)
                if (dr.chance() >= 1.0 || r.nextDouble() < dr.chance()) t += r.nextInt(dr.min(), dr.max() + 1);
            return t;
        }
        double exp = mobs * dr.chance() * (dr.min() + dr.max()) / 2.0;
        long base = (long) Math.floor(exp);
        if (r.nextDouble() < exp - base) base++;
        return base;
    }

    private static long rollXp(Kind k, int mobs) {
        if (k.xpMax <= 0) return 0;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (mobs <= 40) {
            long t = 0;
            for (int i = 0; i < mobs; i++) t += r.nextInt(k.xpMin, k.xpMax + 1);
            return t;
        }
        double exp = mobs * (k.xpMin + k.xpMax) / 2.0;
        long base = (long) Math.floor(exp);
        if (r.nextDouble() < exp - base) base++;
        return base;
    }

    /* ============ أمر الإعطاء ============ */
    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!c.getName().equalsIgnoreCase("spawnergive")) return false;
        if (!s.hasPermission("flaronspawner.admin")) { s.sendMessage("§cNo permission."); return true; }
        if (a.length < 2) { s.sendMessage("§e/spawnergive <player> <pig|cow|zombie|skeleton|blaze|irongolem> [amount]"); return true; }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null) { s.sendMessage("§cPlayer not found."); return true; }
        Kind k = Kind.find(a[1]);
        if (k == null) { s.sendMessage("§cUnknown spawner type."); return true; }
        int n = 1;
        if (a.length > 2) {
            try { n = Math.max(1, Math.min(2304, Integer.parseInt(a[2]))); } catch (NumberFormatException ex) { s.sendMessage("§cBad amount."); return true; }
        }
        giveSpawners(t, k, n);
        s.sendMessage(PFX + "§aGave " + t.getName() + " " + n + "x " + k.label + " Spawner");
        return true;
    }

    private ItemStack makeSpawner(Kind k, int amount) {
        ItemStack it = new ItemStack(Material.SPAWNER);
        BlockStateMeta bsm = (BlockStateMeta) it.getItemMeta();
        CreatureSpawner cs = (CreatureSpawner) bsm.getBlockState();
        cs.setSpawnedType(k.type);
        bsm.setBlockState(cs);
        bsm.setDisplayName("§e" + k.label + " Spawner");
        it.setItemMeta(bsm);
        it.setAmount(amount);
        return it;
    }

    private void giveSpawners(Player p, Kind k, int n) {
        while (n > 0) {
            int c = Math.min(n, 64);
            Map<Integer, ItemStack> left = p.getInventory().addItem(makeSpawner(k, c));
            left.values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
            n -= c;
        }
    }

    private static Kind kindOf(ItemStack it) {
        if (it == null || it.getType() != Material.SPAWNER || !it.hasItemMeta()) return null;
        if (it.getItemMeta() instanceof BlockStateMeta bsm && bsm.hasBlockState()
            && bsm.getBlockState() instanceof CreatureSpawner cs) {
            EntityType t = cs.getSpawnedType();
            return t == null ? null : Kind.of(t);
        }
        return null;
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    /* ============ وضع / دمج / كسر ============ */
    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent ev) {
        Kind k = kindOf(ev.getItemInHand());
        if (k == null) return;
        Block b = ev.getBlockPlaced();
        Data d = new Data(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), k);
        spawners.put(d.key(), d);
        Bukkit.getScheduler().runTask(this, () -> {
            if (b.getType() != Material.SPAWNER) return;
            BlockState st = b.getState();
            if (st instanceof CreatureSpawner cs) {
                cs.setSpawnedType(k.type);
                cs.setRequiredPlayerRange(0);   // يوقف السبون الحقيقي، الإنتاج وهمي
                cs.update(true, false);
            }
        });
        ev.getPlayer().sendMessage(PFX + "§aPlaced a §f" + k.label + " Spawner§a. Right click it to open.");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent ev) {
        if (ev.getAction() != Action.RIGHT_CLICK_BLOCK || ev.getHand() != EquipmentSlot.HAND) return;
        Block b = ev.getClickedBlock();
        if (b == null || b.getType() != Material.SPAWNER) return;
        Data d = spawners.get(key(b));
        if (d == null) return;
        Player p = ev.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        Kind hk = kindOf(hand);
        // شيفت + بلوك عادي بإيدك = يبني جنب السبونر
        if (p.isSneaking() && hk == null && hand.getType().isBlock() && !hand.getType().isAir()) return;
        ev.setCancelled(true);
        if (hk != null) { merge(p, d, hand, hk); return; }
        openMain(p, d);
    }

    private void merge(Player p, Data d, ItemStack hand, Kind hk) {
        if (hk != d.kind) { p.sendMessage(PFX + "§cThat's a different spawner type."); return; }
        if (d.count >= MAX_STACK) { p.sendMessage(PFX + "§cMax stack is " + MAX_STACK + "."); return; }
        int want = p.isSneaking() ? hand.getAmount() : 1;
        int add = Math.min(want, MAX_STACK - d.count);
        d.count += add;
        int rest = hand.getAmount() - add;
        if (rest <= 0) p.getInventory().setItemInMainHand(null);
        else { hand.setAmount(rest); p.getInventory().setItemInMainHand(hand); }
        p.sendMessage(PFX + "§aStacked §f+" + add + " §a(now §f" + d.count + "§a/" + MAX_STACK + ")");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent ev) {
        Block b = ev.getBlock();
        if (b.getType() != Material.SPAWNER) return;
        Data d = spawners.get(key(b));
        if (d == null) return;
        Player p = ev.getPlayer();
        ItemStack tool = p.getInventory().getItemInMainHand();
        boolean silk = tool.getType() != Material.AIR && tool.getEnchantmentLevel(Enchantment.SILK_TOUCH) > 0;
        if (!silk && p.getGameMode() != GameMode.CREATIVE) {
            ev.setCancelled(true);
            p.sendMessage(PFX + "§cYou need a Silk Touch pickaxe to break spawners.");
            return;
        }
        ev.setDropItems(false);
        ev.setExpToDrop(0);
        spawners.remove(d.key());
        giveSpawners(p, d.kind, d.count);
        for (Material m : new ArrayList<>(d.loot.keySet())) {
            int amt = d.loot.get(m);
            while (amt > 0) {
                int c = Math.min(amt, m.getMaxStackSize());
                Map<Integer, ItemStack> left = p.getInventory().addItem(new ItemStack(m, c));
                left.values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
                amt -= c;
            }
        }
        if (d.xp > 0) p.giveExp((int) Math.min(Integer.MAX_VALUE, d.xp));
        p.sendMessage(PFX + "§aPicked up §f" + d.count + "x " + d.kind.label + " Spawner§a, loot and XP.");
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawnerSpawn(SpawnerSpawnEvent ev) {
        CreatureSpawner s = ev.getSpawner();
        if (s != null && spawners.containsKey(key(s.getBlock()))) ev.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent ev) {
        ev.blockList().removeIf(b -> spawners.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent ev) {
        ev.blockList().removeIf(b -> spawners.containsKey(key(b)));
    }

    /* ============ الواجهة الرئيسية ============ */
    private boolean valid(Data d) { return spawners.get(d.key()) == d; }

    private void openMain(Player p, Data d) {
        MainH h = new MainH(d);
        h.inv = Bukkit.createInventory(h, 27, d.count + " " + d.kind.label + " Spawner");
        refreshMain(h);
        p.openInventory(h.inv);
    }

    private void refreshMain(MainH h) {
        Data d = h.d;
        Inventory inv = h.inv;
        inv.clear();
        inv.setItem(11, named(Material.CHEST, "§eLoot",
            "§7Stored items: §f" + d.total() + "§7/" + d.capacity(),
            "§7Value: §a$" + fmt(d.value()), "", "§eClick to open"));

        int mobs = d.count * MOBS_PER_CYCLE;
        List<String> lore = new ArrayList<>();
        lore.add("§7Mob: §f" + d.kind.label);
        lore.add("§7Stack: §f" + d.count + "§7/" + MAX_STACK);
        lore.add("§7Spawn rate: §f" + mobs + " mobs §7every §f" + INTERVAL_SEC + "s");
        lore.add("§7Per minute: §f" + (mobs * 60 / INTERVAL_SEC) + " mobs");
        lore.add("§7Storage: §f" + d.total() + "§7/" + d.capacity());
        lore.add("");
        lore.add("§7Drops:");
        for (Drop dr : d.kind.drops)
            lore.add("§8- §f" + pretty(dr.mat()) + " §7" + dr.min() + "-" + dr.max()
                + (dr.chance() < 1.0 ? " §8(" + fmt(dr.chance() * 100) + "%)" : ""));
        if (d.kind.xpMax > 0) lore.add("§8- §fXP §7" + d.kind.xpMin + (d.kind.xpMax != d.kind.xpMin ? "-" + d.kind.xpMax : "") + " each");
        lore.add("");
        lore.add("§7Right click with a " + d.kind.label + " spawner to stack");
        ItemStack head = new ItemStack(d.kind.head);
        ItemMeta hm = head.getItemMeta();
        hm.setDisplayName("§e" + d.count + "x " + d.kind.label + " Spawner");
        hm.setLore(lore);
        head.setItemMeta(hm);
        inv.setItem(13, head);

        inv.setItem(15, named(Material.EXPERIENCE_BOTTLE, "§aCollect XP",
        "§7Stored XP: §f" + d.xp, "", "§eClick to collect"));
    }

    /* ============ واجهة اللوت ============ */
    private void openLoot(Player p, Data d) {
        LootH h = new LootH(d);
        h.inv = Bukkit.createInventory(h, 54, "Spawner Loot");
        refreshLoot(h);
        p.openInventory(h.inv);
    }

    private void refreshLoot(LootH h) {
        Data d = h.d;
        Inventory inv = h.inv;
        inv.clear();
        h.shown.clear();
        List<Map.Entry<Material, Integer>> es = new ArrayList<>(d.loot.entrySet());
        es.sort(Map.Entry.comparingByKey());
        int slot = 0;
        for (Map.Entry<Material, Integer> e : es) {
            int a = e.getValue();
            while (a > 0 && slot < 45) {
                int c = Math.min(a, e.getKey().getMaxStackSize());
                ItemStack it = new ItemStack(e.getKey(), c);
                ItemMeta m = it.getItemMeta();
                m.setLore(List.of("§7In storage: §f" + e.getValue(), "§eClick to take"));
                it.setItemMeta(m);
                inv.setItem(slot, it);
                h.shown.put(slot, it);
                slot++;
                a -= c;
            }
        }
        inv.setItem(45, named(Material.BARRIER, "§cBack"));
        inv.setItem(47, named(Material.HOPPER, "§eTake all", "§7Moves everything to your inventory"));
        inv.setItem(49, named(Material.EMERALD, "§aSell all loot",
            "§7Value: §a$" + fmt(d.value()), "§7Items: §f" + d.total(), "", "§eClick to sell"));
    }

    private int take(Player p, Data d, Material m, int c) {
        int have = d.loot.getOrDefault(m, 0);
        c = Math.min(c, have);
        if (c <= 0) return 0;
        Map<Integer, ItemStack> left = p.getInventory().addItem(new ItemStack(m, c));
        int notTaken = 0;
        for (ItemStack x : left.values()) notTaken += x.getAmount();
        int taken = c - notTaken;
        if (taken <= 0) return 0;
        int nv = have - taken;
        if (nv <= 0) d.loot.remove(m); else d.loot.put(m, nv);
        return taken;
    }

    private void takeAll(Player p, Data d) {
        int total = 0;
        boolean full = false;
        for (Material m : new ArrayList<>(d.loot.keySet())) {
            while (d.loot.getOrDefault(m, 0) > 0) {
                int want = Math.min(d.loot.get(m), m.getMaxStackSize());
                int got = take(p, d, m, want);
                total += got;
                if (got < want) { full = true; break; }
            }
            if (full) break;
        }
        if (total == 0) p.sendMessage(PFX + (full ? "§cYour inventory is full." : "§cNothing to take."));
        else p.sendMessage(PFX + "§aTook §f" + total + " items" + (full ? " §c(inventory full)" : ""));
    }

    private void sellAll(Player p, Data d) {
        double value = d.value();
        if (d.loot.isEmpty() || value <= 0) { p.sendMessage(PFX + "§cNothing to sell."); return; }
        int items = d.total();
        if (!giveMoney(p, value)) { p.sendMessage(PFX + "§cEconomy error (EssentialsX needed). Nothing was sold."); return; }
        d.loot.clear();
        p.sendMessage(PFX + "§aSold §f" + items + " items §afor §f$" + fmt(value));
    }

    /** يضيف فلوس عبر EssentialsX بالـ reflection */
    private boolean giveMoney(Player p, double amount) {
        Plugin ess = getServer().getPluginManager().getPlugin("Essentials");
        if (ess == null) return false;
        try {
            Method gu = null;
            for (Class<?> pt : new Class<?>[]{Player.class, Object.class}) {
                try { gu = ess.getClass().getMethod("getUser", pt); break; } catch (NoSuchMethodException ignored) { }
            }
            if (gu == null) return false;
            Object u = gu.invoke(ess, p);
            BigDecimal bal = (BigDecimal) u.getClass().getMethod("getMoney").invoke(u);
            u.getClass().getMethod("setMoney", BigDecimal.class).invoke(u, bal.add(BigDecimal.valueOf(amount)));
            return true;
        } catch (Throwable t) {
            getLogger().warning("Economy error: " + t);
            return false;
        }
    }

    /* ============ كليكات ============ */
    @EventHandler
    public void onDrag(InventoryDragEvent ev) {
        InventoryHolder h = ev.getView().getTopInventory().getHolder();
        if (h instanceof MainH || h instanceof LootH) ev.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent ev) {
        Inventory top = ev.getView().getTopInventory();
        InventoryHolder h = top.getHolder();
        if (!(h instanceof MainH) && !(h instanceof LootH)) return;
        ev.setCancelled(true);
        if (!(ev.getWhoClicked() instanceof Player p)) return;
        int slot = ev.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) return;

        if (h instanceof MainH m) {
            if (!valid(m.d)) { p.closeInventory(); return; }
            if (slot == 11) openLoot(p, m.d);
            else if (slot == 15) {
                if (m.d.xp <= 0) { p.sendMessage(PFX + "§cNo XP stored."); return; }
                long xp = m.d.xp;
                m.d.xp = 0;
                p.giveExp((int) Math.min(Integer.MAX_VALUE, xp));
                p.sendMessage(PFX + "§aCollected §f" + xp + " XP");
                refreshMain(m);
            }
            return;
        }

        LootH l = (LootH) h;
        if (!valid(l.d)) { p.closeInventory(); return; }
        if (slot == 45) { openMain(p, l.d); return; }
        if (slot == 47) { takeAll(p, l.d); refreshLoot(l); return; }
        if (slot == 49) { sellAll(p, l.d); refreshLoot(l); return; }
        ItemStack shown = l.shown.get(slot);
        if (shown != null) {
            int got = take(p, l.d, shown.getType(), shown.getAmount());
            if (got == 0) p.sendMessage(PFX + "§cYour inventory is full.");
            refreshLoot(l);
        }
    }

    /* ============ أدوات ============ */
    private static ItemStack named(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta mt = it.getItemMeta();
        mt.setDisplayName(name);
        if (lore.length > 0) mt.setLore(List.of(lore));
        it.setItemMeta(mt);
        return it;
    }

    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    static String fmt(double d) {
        if (d == Math.floor(d)) return String.format(Locale.US, "%,d", (long) d);
        return String.format(Locale.US, "%,.2f", d);
    }

    static String pretty(Material m) {
        StringBuilder sb = new StringBuilder();
        for (String w : m.name().toLowerCase(Locale.ROOT).split("_"))
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        return sb.toString().trim();
    }
}
