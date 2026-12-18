package com.primepractice;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;

public final class PrimePractice extends JavaPlugin implements Listener, CommandExecutor {
    private final Map<UUID,Integer> wins=new HashMap<>(), streaks=new HashMap<>();
    private final Map<UUID,String> tiers=new HashMap<>();
    private final Map<UUID,UUID> opponents=new HashMap<>();
    private final Set<UUID> rankedQueue=new LinkedHashSet<>(), unrankedQueue=new LinkedHashSet<>(), ready=new HashSet<>();
    private final Set<UUID> inMatch=new HashSet<>();
    private final Map<UUID,String> playerMode=new HashMap<>();
    private final Map<UUID,Location> returnLocations=new HashMap<>();
    private final Map<UUID,ItemStack[]> savedKits=new HashMap<>();
    private final Map<UUID,Inventory> editors=new HashMap<>();
    private static final String[] ORDER={"LT5","HT5","LT4","HT4","LT3","HT3","LT2","HT2","LT1","HT1"};
    private final Map<UUID,Long> countdowns=new HashMap<>();

    @Override public void onEnable(){
        saveDefaultConfig(); loadData();
        Objects.requireNonNull(getCommand("practice")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this,this);
        getLogger().info("PrimePractice enabled. Configure arenas in config.yml.");
    }
    @Override public void onDisable(){ saveData(); }

    private void loadData(){
        ConfigurationSection sec=getConfig().getConfigurationSection("data.players");
        if(sec==null)return;
        for(String s:sec.getKeys(false))try{
            UUID id=UUID.fromString(s); wins.put(id,sec.getInt(s+".wins"));
            streaks.put(id,sec.getInt(s+".streak")); tiers.put(id,sec.getString(s+".tier","LT5"));
        }catch(Exception ignored){}
    }
    private void saveData(){
        getConfig().set("data.players",null);
        for(UUID id:wins.keySet()){
            String p="data.players."+id;
            getConfig().set(p+".wins",wins.getOrDefault(id,0));
            getConfig().set(p+".streak",streaks.getOrDefault(id,0));
            getConfig().set(p+".tier",tiers.getOrDefault(id,"LT5"));
        }
        saveConfig();
    }
    private int wins(UUID id){return wins.getOrDefault(id,0);}
    private int need(String t){return getConfig().getInt("tiers."+t,0);}
    private int index(String t){for(int i=0;i<ORDER.length;i++)if(ORDER[i].equals(t))return i;return 0;}
    private String tier(UUID id){return tiers.getOrDefault(id,"LT5");}
    private String tierForStreak(int n){String out="LT5";for(String t:ORDER)if(n>=need(t))out=t;return out;}
    private ItemStack item(Material m,String name){
        ItemStack it=new ItemStack(m); ItemMeta meta=it.getItemMeta();
        if(meta!=null){meta.setDisplayName(ChatColor.translateAlternateColorCodes('&',name));it.setItemMeta(meta);} return it;
    }
    private void lobbyItems(Player p){
        p.getInventory().clear();
        p.getInventory().setItem(0,item(Material.IRON_SWORD,"&aRanked"));
        p.getInventory().setItem(1,item(Material.DIAMOND_SWORD,"&bUnranked"));
        p.getInventory().setItem(4,item(Material.BOOK,"&eKit Editor"));
        p.getInventory().setItem(8,item(Material.PLAYER_HEAD,"&dProfile"));
    }
    @EventHandler public void join(PlayerJoinEvent e){lobbyItems(e.getPlayer());}
    @EventHandler public void quit(PlayerQuitEvent e){
        UUID id=e.getPlayer().getUniqueId(); rankedQueue.remove(id);unrankedQueue.remove(id);ready.remove(id);
        UUID other=opponents.get(id); if(other!=null){Player op=Bukkit.getPlayer(other);if(op!=null)finishMatch(e.getPlayer(),op,false);}
    }
    private void queue(Player p,boolean ranked){
        UUID id=p.getUniqueId(); Set<UUID> q=ranked?rankedQueue:unrankedQueue;
        rankedQueue.remove(id);unrankedQueue.remove(id); q.add(id); playerMode.put(id,ranked?"ranked":"unranked");
        p.sendMessage(ChatColor.YELLOW+"Searching for an opponent...");
        UUID found=null;
        for(UUID candidate:q)if(!candidate.equals(id)&&Bukkit.getPlayer(candidate)!=null){found=candidate;break;}
        if(found==null)return;
        q.remove(id);q.remove(found);
        Player other=Bukkit.getPlayer(found);if(other==null)return;
        opponents.put(id,found);opponents.put(found,id);ready.remove(id);ready.remove(found);
        p.sendMessage(ChatColor.GREEN+"Opponent found! Right-click a fence when ready.");
        other.sendMessage(ChatColor.GREEN+"Opponent found! Right-click a fence when ready.");
        p.sendTitle(ChatColor.GREEN+"Opponent found",ChatColor.YELLOW+"Right-click a fence when ready",10,80,10);
        other.sendTitle(ChatColor.GREEN+"Opponent found",ChatColor.YELLOW+"Right-click a fence when ready",10,80,10);
    }
    @EventHandler public void interact(PlayerInteractEvent e){
        Player p=e.getPlayer(); UUID id=p.getUniqueId();
        if(e.getClickedBlock()!=null && e.getClickedBlock().getType().name().endsWith("FENCE")
                && (e.getAction().name().contains("RIGHT_CLICK")) && opponents.containsKey(id) && !inMatch.contains(id)){
            e.setCancelled(true); ready.add(id); p.sendMessage(ChatColor.GREEN+"You are ready!");
            UUID oid=opponents.get(id);
            if(ready.contains(oid)) startMatch(p,Bukkit.getPlayer(oid));
            return;
        }
        ItemStack hand=e.getItem(); if(hand==null||!hand.hasItemMeta())return;
        String n=ChatColor.stripColor(hand.getItemMeta().getDisplayName());
        if(n==null)return;
        if(n.equalsIgnoreCase("Ranked")){e.setCancelled(true);queue(p,true);}
        else if(n.equalsIgnoreCase("Unranked")){e.setCancelled(true);queue(p,false);}
        else if(n.equalsIgnoreCase("Kit Editor")){e.setCancelled(true);openKitEditor(p);}
        else if(n.equalsIgnoreCase("Profile")){e.setCancelled(true);profile(p);}
    }
    private void startMatch(Player a,Player b){
        if(a==null||b==null)return;
        Location l1=readLocation("arena.spawn1"),l2=readLocation("arena.spawn2");
        if(l1==null||l2==null){a.sendMessage(ChatColor.RED+"Arena not configured. Admin: /practice setspawn1 and /practice setspawn2");b.sendMessage(ChatColor.RED+"Arena not configured.");return;}
        inMatch.add(a.getUniqueId());inMatch.add(b.getUniqueId());
        returnLocations.put(a.getUniqueId(),a.getLocation());returnLocations.put(b.getUniqueId(),b.getLocation());
        applyKit(a);applyKit(b);a.teleport(l1);b.teleport(l2);
        new BukkitRunnable(){int n=3;
            public void run(){
                if(!a.isOnline()||!b.isOnline()){cancel();return;}
                if(n>0){a.sendTitle(ChatColor.YELLOW+""+n,"",0,20,0);b.sendTitle(ChatColor.YELLOW+""+n,"",0,20,0);n--;}
                else{a.sendTitle(ChatColor.RED+"FIGHT!","",0,30,5);b.sendTitle(ChatColor.RED+"FIGHT!","",0,30,5);cancel();}
            }
        }.runTaskTimer(this,0,20);
    }
    private Location readLocation(String path){
        String w=getConfig().getString(path+".world"); if(w==null||Bukkit.getWorld(w)==null)return null;
        return new Location(Bukkit.getWorld(w),getConfig().getDouble(path+".x"),getConfig().getDouble(path+".y"),getConfig().getDouble(path+".z"),
                (float)getConfig().getDouble(path+".yaw"),(float)getConfig().getDouble(path+".pitch"));
    }
    private void applyKit(Player p){
        ItemStack[] kit=savedKits.get(p.getUniqueId());
        if(kit!=null)p.getInventory().setContents(cloneItems(kit));
        else p.getInventory().clear();
        p.setHealth(20);p.setFoodLevel(20);p.setFireTicks(0);
    }
    private ItemStack[] cloneItems(ItemStack[] items){
        ItemStack[] copy=new ItemStack[items.length];for(int i=0;i<items.length;i++)copy[i]=items[i]==null?null:items[i].clone();return copy;
    }
    private void openKitEditor(Player p){
        Inventory inv=Bukkit.createInventory(p,54,ChatColor.DARK_GRAY+"Kit Editor - Save");
        ItemStack[] kit=savedKits.get(p.getUniqueId());
        if(kit!=null)inv.setContents(cloneItems(kit));
        inv.setItem(53,item(Material.EMERALD,"&aSave Kit"));
        editors.put(p.getUniqueId(),inv);p.openInventory(inv);
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getWhoClicked() instanceof Player p))return;
        if(!e.getView().getTitle().equals(ChatColor.DARK_GRAY+"Kit Editor - Save"))return;
        if(e.getRawSlot()==53){e.setCancelled(true);ItemStack[] contents=e.getInventory().getContents();savedKits.put(p.getUniqueId(),Arrays.copyOf(contents,36));p.closeInventory();p.sendMessage(ChatColor.GREEN+"Kit saved.");return;}
        if(e.getRawSlot()>=54)e.setCancelled(true);
    }
    @EventHandler public void close(InventoryCloseEvent e){
        if(e.getView().getTitle().equals(ChatColor.DARK_GRAY+"Kit Editor - Save"))editors.remove(e.getPlayer().getUniqueId());
    }
    private void profile(Player p){
        UUID id=p.getUniqueId();p.sendMessage(ChatColor.GOLD+"===== Profile =====");
        p.sendMessage(ChatColor.YELLOW+"Tier: "+tier(id)+" | Wins: "+wins(id)+" | Win streak: "+streaks.getOrDefault(id,0));
    }
    @EventHandler public void death(PlayerDeathEvent e){
        Player loser=e.getEntity(), winner=loser.getKiller(); UUID lid=loser.getUniqueId();
        UUID oid=opponents.get(lid);
        if(oid==null||winner==null||!oid.equals(winner.getUniqueId()))return;
        boolean ranked="ranked".equals(playerMode.get(lid));
        if(ranked){
            int reduced=Math.max(0,wins(lid)-5);wins.put(lid,reduced);streaks.put(lid,0);
            String old=tier(lid);int ix=index(old);
            if(ix>0 && reduced<need(old))tiers.put(lid,ORDER[ix-1]);
            UUID wid=winner.getUniqueId();int st=streaks.getOrDefault(wid,0)+1;
            streaks.put(wid,st);wins.put(wid,wins(wid)+1);tiers.put(wid,tierForStreak(st));
        }
        Bukkit.getScheduler().runTask(this,()->finishMatch(loser,winner,true));
        saveData();
    }
    private void finishMatch(Player loser,Player winner,boolean normal){
        UUID l=loser.getUniqueId(),w=winner.getUniqueId();
        opponents.remove(l);opponents.remove(w);ready.remove(l);ready.remove(w);inMatch.remove(l);inMatch.remove(w);
        Location lr=returnLocations.remove(l),wr=returnLocations.remove(w);
        if(loser.isOnline()){loser.getInventory().clear();if(lr!=null)loser.teleport(lr);lobbyItems(loser);loser.sendMessage(ChatColor.RED+(normal?"You lost. -5 wins; streak reset.":"Match cancelled."));}
        if(winner.isOnline()){winner.getInventory().clear();if(wr!=null)winner.teleport(wr);lobbyItems(winner);if(normal)winner.sendMessage(ChatColor.GREEN+"You won!");}
        saveData();
    }
    @Override public boolean onCommand(CommandSender s,Command c,String label,String[] a){
        if(!(s instanceof Player p)){s.sendMessage("Players only.");return true;}
        if(a.length==0){lobbyItems(p);p.sendMessage(ChatColor.AQUA+"/practice setspawn1 | setspawn2 | setlobby | reload");return true;}
        if(!p.hasPermission("primepractice.admin")){p.sendMessage(ChatColor.RED+"No permission.");return true;}
        String sub=a[0].toLowerCase(Locale.ROOT);
        if(sub.equals("setspawn1")||sub.equals("setspawn2")||sub.equals("setlobby")){
            String path=sub.equals("setspawn1")?"arena.spawn1":sub.equals("setspawn2")?"arena.spawn2":"lobby";
            Location l=p.getLocation();getConfig().set(path+".world",l.getWorld().getName());getConfig().set(path+".x",l.getX());getConfig().set(path+".y",l.getY());getConfig().set(path+".z",l.getZ());getConfig().set(path+".yaw",l.getYaw());getConfig().set(path+".pitch",l.getPitch());saveConfig();
            p.sendMessage(ChatColor.GREEN+path+" saved.");return true;
        }
        if(sub.equals("reload")){reloadConfig();p.sendMessage(ChatColor.GREEN+"Reloaded.");return true;}
        p.sendMessage(ChatColor.YELLOW+"/practice setspawn1, setspawn2, setlobby, reload");return true;
    }
}
