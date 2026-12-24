package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.Dons;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Effect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

/**
 * Les objets posés sur les panneaux. Un objet est gardé dans les données du panneau ({@link SignStore}) et dessiné
 * chez les joueurs par un item_display qui n'existe que chez eux ({@link Displays}). Tout se fait dans l'événement, sur
 * le thread du chunk du panneau : vider la face et rendre l'objet arrivent dans le même tick, l'objet ne peut donc
 * ressortir qu'une fois.
 */
final class SignItems {

    static final String USE = "shitemsigns.use";
    static final String BYPASS = "shitemsigns.bypass";

    /** Marque d'InteractiveSigns : NamespacedKey.fromString("interactivesigns.front") tombe dans l'espace minecraft. */
    private static final NamespacedKey OLD_FRONT = NamespacedKey.minecraft("interactivesigns.front");
    private static final NamespacedKey OLD_BACK = NamespacedKey.minecraft("interactivesigns.back");

    /** Ce que devient un ancien objet (vraie entité) au chargement de son chunk. */
    enum Adopted { NOT_OURS, MOVED, MOVED_LEGACY, ORPHAN, ALREADY }

    private final SHItemSigns plugin;
    private final SignStore store;
    private final Displays displays;
    /** Marque des objets de SHItemSigns 1.x (item_display réels) : la face occupée. */
    private final NamespacedKey oldSideKey;
    private final IslandGuard islands;
    private final RegionGuard regions;
    private volatile boolean guardFailureLogged;

    SignItems(SHItemSigns plugin, SignStore store, Displays displays, IslandGuard islands, RegionGuard regions) {
        this.plugin = plugin;
        this.store = store;
        this.displays = displays;
        this.oldSideKey = new NamespacedKey(plugin, "side");
        this.islands = islands;
        this.regions = regions;
    }

    // ------------------------------------------------------------------ données

    /** Objet posé sur cette face du panneau, ou null. */
    SignItem on(Block block, Side side) {
        return block.getState(false) instanceof Sign sign ? store.get(sign, side) : null;
    }

    boolean occupied(Block block, Side side) {
        return block.getState(false) instanceof Sign sign && store.has(sign, side);
    }

    /** Nombre d'essais de lecture d'un chunk dont la liste des blocs à données bouge pendant qu'on la lit. */
    private static final int INDEX_ATTEMPTS = 6;

    private final AtomicBoolean indexFailureLogged = new AtomicBoolean();

    /**
     * Faces occupées des panneaux d'un chunk qui vient d'être chargé, mises dans l'index des objets dessinés. Un chunk
     * qui vient de passer en « complet » peut encore voir sa liste de blocs à données changer sur le fil d'une autre
     * région pendant qu'on la parcourt : la lecture échoue alors (liste de fastutil vue en cours de modification) et est
     * reprise quelques ticks plus tard sur le fil de la région du chunk. Ceux qui ont déjà le chunk reçoivent alors les
     * objets ({@link Displays#index}), rien n'est perdu.
     */
    void index(Chunk chunk) {
        if (!tryIndex(chunk)) {
            retryIndex(chunk, 1);
        }
    }

    private void retryIndex(Chunk chunk, int attempt) {
        if (attempt >= INDEX_ATTEMPTS) {
            if (indexFailureLogged.compareAndSet(false, true)) {
                plugin.getLogger().warning("Objets des panneaux du chunk " + chunk.getWorld().getName() + " "
                        + chunk.getX() + ", " + chunk.getZ() + " non lus après " + INDEX_ATTEMPTS + " essais : ils s'afficheront "
                        + "à la prochaine charge du chunk (premier cas seul signalé).");
            }
            return;
        }
        try {
            Bukkit.getRegionScheduler().runDelayed(plugin, chunk.getWorld(), chunk.getX(), chunk.getZ(), task -> {
                if (chunk.isLoaded() && !tryIndex(chunk)) {
                    retryIndex(chunk, attempt + 1);
                }
            }, 2L * attempt);
        } catch (IllegalPluginAccessException e) {
            // plugin en arrêt : plus rien à dessiner
        }
    }

    /** Lit les panneaux du chunk ; faux si la liste des blocs à données a changé pendant la lecture. */
    private boolean tryIndex(Chunk chunk) {
        Map<Displays.Face, SignItem> found = null;
        try {
            for (BlockState state : chunk.getTileEntities(block -> Layout.isSign(block.getType()), false)) {
                if (!(state instanceof Sign sign) || !store.hasAny(sign)) {
                    continue;
                }
                for (Side side : Side.values()) {
                    SignItem item = store.get(sign, side);
                    if (item != null) {
                        if (found == null) {
                            found = new HashMap<>();
                        }
                        found.put(Displays.Face.of(state.getBlock(), side), item);
                    }
                }
            }
        } catch (NullPointerException | ConcurrentModificationException | IndexOutOfBoundsException e) {
            return false;
        }
        if (found != null) {
            displays.index(chunk, found);
        }
        return true;
    }

    // ------------------------------------------------------------------ anciens objets (vraies entités)

    private final AtomicInteger moved = new AtomicInteger();
    private final AtomicInteger movedLegacy = new AtomicInteger();
    private final AtomicInteger orphans = new AtomicInteger();
    private final AtomicBoolean reportPending = new AtomicBoolean();

    /**
     * Objet posé avant 2.0 (item_display réel de SHItemSigns 1.x ou d'InteractiveSigns) : l'objet, sa transformation
     * et son orientation passent dans les données du panneau, puis l'entité est retirée. Celui dont le panneau n'existe
     * plus est seulement retiré. Une face déjà occupée (reprise déjà faite, entité pas encore sauvegardée sans elle)
     * garde son objet : l'entité est retirée sans rien ajouter.
     */
    Adopted adopt(ItemDisplay display) {
        PersistentDataContainer data = display.getPersistentDataContainer();
        String marked = data.get(oldSideKey, PersistentDataType.STRING);
        boolean legacy = marked == null;
        Side side;
        if (marked != null) {
            side = "back".equals(marked) ? Side.BACK : Side.FRONT;
        } else if (data.has(OLD_FRONT)) {
            side = Side.FRONT;
        } else if (data.has(OLD_BACK)) {
            side = Side.BACK;
        } else {
            return Adopted.NOT_OURS;
        }
        Location at = display.getLocation();
        Block block = at.getBlock();
        ItemStack stack = display.getItemStack();
        if (!(block.getState(false) instanceof Sign sign) || stack.isEmpty()) {
            display.remove();
            count(orphans);
            return Adopted.ORPHAN;
        }
        if (store.has(sign, side)) {
            display.remove();
            return Adopted.ALREADY;
        }
        SignItem item = new SignItem(stack, display.getTransformation(), at.getYaw(), at.getPitch());
        store.set(sign, side, item);
        display.remove();
        displays.put(block, side, item);
        count(legacy ? movedLegacy : moved);
        return legacy ? Adopted.MOVED_LEGACY : Adopted.MOVED;
    }

    /** Une ligne pour toute une série (chargement d'une île). */
    private void count(AtomicInteger counter) {
        counter.incrementAndGet();
        if (reportPending.compareAndSet(false, true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                reportPending.set(false);
                int n = moved.getAndSet(0);
                int legacy = movedLegacy.getAndSet(0);
                int gone = orphans.getAndSet(0);
                plugin.getLogger().info("Objets de panneau rangés dans leur panneau : " + (n + legacy)
                        + " (dont " + legacy + " d'InteractiveSigns), sans panneau supprimés : " + gone + ".");
            }, 200L);
        }
    }

    // ------------------------------------------------------------------ actions

    /**
     * Pose un exemplaire de l'objet tenu en main sur la face, vide. Dans l'ordre : le panneau, la main, puis le dessin. Un dessin
     * qui échoue ne peut donc pas laisser l'objet aux deux endroits.
     */
    boolean place(Block block, Side side, ItemStack hand) {
        if (!(block.getState(false) instanceof Sign sign)) {
            return false;
        }
        Location at = Layout.anchor(block, side);
        SignItem item = new SignItem(hand.asOne(), Layout.transformation(Layout.shape(block.getType()), side, hand.getType()),
                at.getYaw(), at.getPitch());
        store.set(sign, side, item);
        hand.subtract();
        displays.put(block, side, item);
        return true;
    }

    /** Ce que donne une reprise. {@code UNREADABLE} : ce serveur ne sait pas lire l'objet, il reste dans le panneau. */
    enum Taken { NOTHING, TAKEN, UNREADABLE }

    /** Retire l'objet de la face et le met dans l'inventaire (le reste est posé sur le joueur, à son nom). */
    Taken give(Player player, Block block, Side side) {
        if (!(block.getState(false) instanceof Sign sign) || !store.has(sign, side)) {
            return Taken.NOTHING;
        }
        SignItem item = store.get(sign, side);
        if (item == null) {
            return Taken.UNREADABLE;
        }
        store.remove(sign, side);
        give(player, item.stack());
        displays.remove(block, side);
        return Taken.TAKEN;
    }

    /** Rend l'objet comme /give : si l'inventaire est plein, le reste est posé sur le joueur, à son nom. */
    static void give(Player player, ItemStack stack) {
        Dons.donner(player, stack);
    }

    /** Le panneau disparaît : chaque objet tombe au centre du bloc. Rend le nombre d'objets lâchés. */
    int dropAll(Block block) {
        if (!(block.getState(false) instanceof Sign sign)) {
            return 0;
        }
        List<ItemStack> stacks = new ArrayList<>(2);
        List<Side> emptied = new ArrayList<>(2);
        for (Side side : Side.values()) {
            SignItem item = store.get(sign, side);
            // Face vidée avant de lâcher : un second événement pour le même bloc ne trouve plus rien
            if (store.remove(sign, side)) {
                emptied.add(side);
                if (item != null) {
                    stacks.add(item.stack());
                }
            }
        }
        for (ItemStack stack : stacks) {
            block.getWorld().dropItemNaturally(center(block), stack);
        }
        emptied.forEach(side -> displays.remove(block, side));
        return stacks.size();
    }

    /** Panneau qui vient d'être posé avec des données d'objet (copie de bloc en créatif) : elles sont retirées. */
    void strip(Block block) {
        if (block.getState(false) instanceof Sign sign && store.hasAny(sign)) {
            for (Side side : Side.values()) {
                store.remove(sign, side);
                displays.remove(block, side);
            }
        }
    }

    /** Cire le panneau avec le rayon de miel tenu en main (non consommé en créatif), comme le jeu. */
    void wax(Block block, Player player, ItemStack honeycomb) {
        if (!(block.getState() instanceof Sign sign)) {
            return;
        }
        sign.setWaxed(true);
        sign.update(true, false);
        if (player.getGameMode() != GameMode.CREATIVE) {
            honeycomb.subtract();
        }
        plugin.settings().waxSound.play(block.getWorld(), center(block));
        block.getWorld().playEffect(block.getLocation(), Effect.COPPER_WAX_ON, 0);
    }

    /** Retire la cire avec la hache tenue en main, qui perd un point de solidité. */
    void unwax(Block block, Player player) {
        if (!(block.getState() instanceof Sign sign)) {
            return;
        }
        sign.setWaxed(false);
        sign.update(true, false);
        if (player.getGameMode() != GameMode.CREATIVE) {
            player.damageItemStack(EquipmentSlot.HAND, 1);
        }
        plugin.settings().unwaxSound.play(block.getWorld(), center(block));
        block.getWorld().playEffect(block.getLocation(), Effect.COPPER_WAX_OFF, 0);
    }

    private static Location center(Block block) {
        return block.getLocation().add(0.5, 0.5, 0.5);
    }

    // ------------------------------------------------------------------ règles

    /** Vrai si le joueur peut poser (take = false) ou reprendre (take = true) un objet sur ce panneau. */
    boolean allows(Player player, Block sign, boolean take) {
        if (player.hasPermission(BYPASS)) {
            return true;
        }
        if (player.getGameMode() == GameMode.ADVENTURE) {
            return false;
        }
        Location where = sign.getLocation();
        try {
            if (islands != null && !islands.allows(player, where, take)) {
                return false;
            }
            return regions == null || regions.allows(player, where);
        } catch (RuntimeException | LinkageError e) {
            // Une protection qui échoue refuse : mieux vaut un clic sans effet qu'un objet pris chez quelqu'un
            if (!guardFailureLogged) {
                guardFailureLogged = true;
                plugin.getLogger().log(Level.WARNING, "Vérification de protection impossible, action refusée", e);
            }
            return false;
        }
    }

    /** Vrai si l'objet dépasse la taille permise (forme JSON, celle qui part chez chaque joueur à portée). */
    boolean tooHeavy(ItemStack item) {
        int max = plugin.settings().maxItemChars;
        if (max <= 0) {
            return false;
        }
        try {
            return Bukkit.getUnsafe().serializeItemAsJson(item).toString().length() > max;
        } catch (RuntimeException | LinkageError e) {
            // Mesure indisponible sur ce serveur : pas de limite plutôt qu'un clic qui plante
            return false;
        }
    }
}
