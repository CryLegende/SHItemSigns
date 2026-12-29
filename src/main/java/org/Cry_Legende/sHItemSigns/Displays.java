package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.Murs;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Les item_display des objets posés. Ils n'existent que chez les joueurs : envoyés par paquets avec le chunk, retirés
 * quand le joueur oublie le chunk (le client garderait sinon les entités d'un chunk oublié), et envoyés ou retirés
 * chez ceux qui ont le chunk quand un objet est posé ou repris. Le serveur ne garde qu'un index des faces occupées des
 * chunks chargés, tiré des données des panneaux : rien n'est tické, suivi ni sauvegardé, aucun objet ne peut rester
 * sans son panneau.
 * <p>
 * Chaque face garde le même numéro d'entité tant que son chunk reste chargé : un renvoi remplace l'objet chez le
 * joueur au lieu d'en ajouter un. Les écouteurs tournent sur plusieurs threads à la fois : chaque chunk a son verrou,
 * pris pour toute lecture ou écriture de ses faces et pour l'envoi qui va avec.
 * <p>
 * Derrière un mur, l'objet reste chez le joueur sans être dessiné ; le serveur le dit en avance sur ses pas ({@link Murs}).
 */
final class Displays {

    /** Face d'un panneau : position du bloc et face. */
    record Face(int x, int y, int z, Side side) {

        static Face of(Block block, Side side) {
            return new Face(block.getX(), block.getY(), block.getZ(), side);
        }
    }

    /**
     * Boîte de culling (largeur et hauteur de l'entité, vues par le client seulement). Le client l'élargit encore
     * d'un demi-bloc de chaque côté : 1 couvre tout le bloc du panneau et ce qui en dépasse.
     */
    private static final float BOX = 1.0f;

    /** Ce qui est envoyé pour une face : paquets prêts, numéro et UUID d'entité fixes. */
    private static final class Shown {
        final int id;
        final UUID uuid;
        final SignItem item;
        final Object spawn;
        final Object remove;

        Shown(int id, UUID uuid, SignItem item, Object spawn, Object remove) {
            this.id = id;
            this.uuid = uuid;
            this.item = item;
            this.spawn = spawn;
            this.remove = remove;
        }
    }

    /** Faces occupées d'un chunk, sous le verrou de l'objet. */
    private static final class ChunkFaces {
        final World world;
        final int chunkX;
        final int chunkZ;
        final Map<Face, Shown> faces = new HashMap<>(4);

        ChunkFaces(World world, int chunkX, int chunkZ) {
            this.world = world;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
        }
    }

    private final Plugin plugin;
    /** Null quand le serveur n'a pas ce qu'il faut : rien n'est dessiné, les objets restent dans les panneaux. */
    private final Packets packets;
    private final Map<UUID, Map<Long, ChunkFaces>> worlds = new ConcurrentHashMap<>();
    private final Murs walls;
    private volatile float viewRange;
    /** Ce qui arrête le dessin d'un objet, et ce qui le reprend ; faits au premier objet caché, refaits avec la distance. */
    private volatile Ranges ranges;
    private volatile boolean failureLogged;

    private record Ranges(List<?> none, List<?> normal) {
    }

    Displays(Plugin plugin, Packets packets, float viewRange) {
        this.plugin = plugin;
        this.packets = packets;
        this.walls = new Murs(plugin);
        this.viewRange = viewRange;
    }

    /** Chaque tick : les objets qu'un mur vient de cacher à un joueur, et ceux qu'il va revoir. */
    void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            int[] changed = walls.changements(player);
            if (changed.length == 0) {
                continue;
            }
            List<Object> all = new ArrayList<>(changed.length);
            for (int id : changed) {
                all.add(packets.data(id, walls.cache(player, id) ? ranges(player).none() : ranges(player).normal()));
            }
            send(player, packets.together(all));
        }
    }

    private Ranges ranges(Player player) {
        Ranges known = ranges;
        if (known == null) {
            ItemDisplay model = player.getWorld().createEntity(player.getLocation(), ItemDisplay.class);
            ranges = known = new Ranges(packets.range(model, 0), packets.range(model, viewRange));
        }
        return known;
    }

    void quit(Player player) {
        walls.oublier(player.getUniqueId());
    }

    /** L'objet de cette face apparaît chez ce joueur. */
    private void appear(Player player, Face face, Shown shown) {
        if (shown.spawn != null) {
            send(player, shown.spawn);
            walls.poser(player, shown.id, face.x(), face.y(), face.z(), face.x() + 1, face.y() + 1, face.z() + 1);
        }
    }

    private void appear(ChunkFaces faces, Face face, Shown shown) {
        for (Player player : viewers(faces.world, faces.chunkX, faces.chunkZ)) {
            appear(player, face, shown);
        }
    }

    private void vanish(Player player, Shown shown) {
        send(player, shown.remove);
        walls.retirer(player, shown.id);
    }

    private void vanish(ChunkFaces faces, Shown shown) {
        for (Player player : viewers(faces.world, faces.chunkX, faces.chunkZ)) {
            vanish(player, shown);
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xFFFFFFFFL);
    }

    private ChunkFaces chunk(World world, int chunkX, int chunkZ, boolean create) {
        Map<Long, ChunkFaces> chunks = create
                ? worlds.computeIfAbsent(world.getUID(), id -> new ConcurrentHashMap<>())
                : worlds.get(world.getUID());
        if (chunks == null) {
            return null;
        }
        long key = chunkKey(chunkX, chunkZ);
        return create ? chunks.computeIfAbsent(key, k -> new ChunkFaces(world, chunkX, chunkZ)) : chunks.get(key);
    }

    // ------------------------------------------------------------------ objets posés et repris

    /** Un objet est posé sur cette face : il apparaît chez ceux qui ont le chunk (en remplaçant l'ancien s'il y en avait un). */
    void put(Block block, Side side, SignItem item) {
        Shown shown = build(block.getWorld(), Face.of(block, side), item, -1, null);
        ChunkFaces chunk = chunk(block.getWorld(), block.getX() >> 4, block.getZ() >> 4, true);
        synchronized (chunk) {
            Shown old = chunk.faces.put(Face.of(block, side), shown);
            if (old != null) {
                vanish(chunk, old);
            }
            appear(chunk, Face.of(block, side), shown);
        }
    }

    /** L'objet de cette face est repris ou lâché : il disparaît chez ceux qui ont le chunk. */
    void remove(Block block, Side side) {
        ChunkFaces chunk = chunk(block.getWorld(), block.getX() >> 4, block.getZ() >> 4, false);
        if (chunk == null) {
            return;
        }
        synchronized (chunk) {
            Shown old = chunk.faces.remove(Face.of(block, side));
            if (old != null) {
                vanish(chunk, old);
            }
        }
    }

    /**
     * Le bloc a déjà disparu sans que son panneau ait pu être lu (BuildStick) : objets de ses deux faces tels que l'index les
     * connaît, retirés de l'index et de chez ceux qui ont le chunk.
     */
    List<SignItem> removeAll(World world, int x, int y, int z) {
        ChunkFaces chunk = chunk(world, x >> 4, z >> 4, false);
        if (chunk == null) {
            return List.of();
        }
        List<SignItem> items = new ArrayList<>(2);
        synchronized (chunk) {
            for (Side side : Side.values()) {
                Shown old = chunk.faces.remove(new Face(x, y, z, side));
                if (old != null) {
                    vanish(chunk, old);
                    items.add(old.item);
                }
            }
        }
        return items;
    }

    // ------------------------------------------------------------------ chunks

    /**
     * Chunk chargé : ses faces occupées, lues dans les panneaux, entrent dans l'index. Une face déjà connue garde son
     * numéro. Ceux qui ont déjà le chunk (rare : en principe le chunk est chargé avant d'être envoyé) reçoivent les
     * nouvelles.
     */
    void index(Chunk chunk, Map<Face, SignItem> found) {
        World world = chunk.getWorld();
        ChunkFaces faces = chunk(world, chunk.getX(), chunk.getZ(), true);
        List<Map.Entry<Face, SignItem>> missing = new ArrayList<>(found.size());
        synchronized (faces) {
            for (Map.Entry<Face, SignItem> entry : found.entrySet()) {
                if (!faces.faces.containsKey(entry.getKey())) {
                    missing.add(entry);
                }
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // Paquets construits hors du verrou ; une face apparue entre-temps garde son numéro
        List<Shown> built = new ArrayList<>(missing.size());
        for (Map.Entry<Face, SignItem> entry : missing) {
            built.add(build(world, entry.getKey(), entry.getValue(), -1, null));
        }
        synchronized (faces) {
            for (int i = 0; i < built.size(); i++) {
                Shown shown = built.get(i);
                if (faces.faces.putIfAbsent(missing.get(i).getKey(), shown) == null) {
                    appear(faces, missing.get(i).getKey(), shown);
                }
            }
        }
    }

    /** Chunk déchargé côté serveur : ses faces sortent de l'index. Les joueurs l'ont déjà oublié (retrait par sûreté). */
    void forget(Chunk chunk) {
        Map<Long, ChunkFaces> chunks = worlds.get(chunk.getWorld().getUID());
        if (chunks == null) {
            return;
        }
        ChunkFaces faces = chunks.remove(chunkKey(chunk.getX(), chunk.getZ()));
        if (faces == null) {
            return;
        }
        synchronized (faces) {
            for (Shown shown : faces.faces.values()) {
                vanish(faces, shown);
            }
            faces.faces.clear();
        }
    }

    void forgetWorld(World world) {
        worlds.remove(world.getUID());
    }

    /**
     * Le joueur vient de recevoir le chunk : il reçoit ses objets. Une face dont le bloc n'est plus un panneau
     * (retiré sans événement, WorldEdit...) sort de l'index et disparaît chez ceux qui l'avaient encore.
     */
    void show(Player player, Chunk chunk) {
        ChunkFaces faces = chunk(chunk.getWorld(), chunk.getX(), chunk.getZ(), false);
        if (faces == null) {
            return;
        }
        synchronized (faces) {
            for (Iterator<Map.Entry<Face, Shown>> it = faces.faces.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Face, Shown> entry = it.next();
                Face face = entry.getKey();
                if (Layout.isSign(faces.world.getBlockAt(face.x(), face.y(), face.z()).getType())) {
                    appear(player, face, entry.getValue());
                } else {
                    it.remove();
                    vanish(faces, entry.getValue());
                }
            }
        }
    }

    /** Le joueur oublie le chunk : ses objets lui sont retirés. */
    void hide(Player player, Chunk chunk) {
        ChunkFaces faces = chunk(chunk.getWorld(), chunk.getX(), chunk.getZ(), false);
        if (faces == null) {
            return;
        }
        synchronized (faces) {
            for (Shown shown : faces.faces.values()) {
                vanish(player, shown);
            }
        }
    }

    /** Arrêt du plugin : tous les objets sont retirés chez les joueurs (un rechargement à chaud les renvoie). */
    void hideAll() {
        for (Map<Long, ChunkFaces> chunks : worlds.values()) {
            for (ChunkFaces faces : chunks.values()) {
                synchronized (faces) {
                    for (Shown shown : faces.faces.values()) {
                        vanish(faces, shown);
                    }
                }
            }
        }
        worlds.clear();
    }

    /** Nouvelle distance d'affichage : chaque objet connu est reconstruit (même numéro) et renvoyé, ce qui le remplace. */
    void setViewRange(float range) {
        if (range == viewRange) {
            return;
        }
        viewRange = range;
        ranges = null;
        for (Map<Long, ChunkFaces> chunks : worlds.values()) {
            for (ChunkFaces faces : chunks.values()) {
                synchronized (faces) {
                    for (Map.Entry<Face, Shown> entry : faces.faces.entrySet()) {
                        Shown old = entry.getValue();
                        Shown shown = build(faces.world, entry.getKey(), old.item, old.id, old.uuid);
                        entry.setValue(shown);
                        appear(faces, entry.getKey(), shown);
                    }
                }
            }
        }
    }

    /** Nombre de faces occupées connues dans les chunks chargés. */
    int size() {
        int n = 0;
        for (Map<Long, ChunkFaces> chunks : worlds.values()) {
            for (ChunkFaces faces : chunks.values()) {
                synchronized (faces) {
                    n += faces.faces.size();
                }
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ paquets

    /**
     * Paquets d'une face. L'item_display est construit par le monde mais jamais ajouté : il ne sert qu'à produire,
     * avec les réglages qu'avaient les vraies entités, exactement les données qu'un joueur recevait pour elles. Un
     * numéro négatif en prend un nouveau (celui de l'entité construite).
     */
    private Shown build(World world, Face face, SignItem item, int id, UUID uuid) {
        if (packets == null) {
            return new Shown(id, uuid, item, null, null);
        }
        try {
            Location at = new Location(world, face.x() + 0.5, face.y() + 0.5, face.z() + 0.5, item.yaw(), item.pitch());
            ItemDisplay display = world.createEntity(at, ItemDisplay.class);
            display.setItemStack(item.item());
            display.setTransformation(item.transformation());
            display.setDisplayWidth(BOX);
            display.setDisplayHeight(BOX);
            display.setViewRange(viewRange);
            int entityId = id >= 0 ? id : display.getEntityId();
            UUID entityUuid = uuid != null ? uuid : display.getUniqueId();
            Object spawn = packets.spawn(display, entityId, entityUuid, at.getX(), at.getY(), at.getZ(), item.yaw(), item.pitch());
            return new Shown(entityId, entityUuid, item, spawn, packets.remove(entityId));
        } catch (RuntimeException | LinkageError e) {
            // Éléments internes du serveur changés : cet objet reste dans son panneau sans être dessiné, rien ne casse
            if (!failureLogged) {
                failureLogged = true;
                plugin.getLogger().log(Level.WARNING, "Paquets d'un objet de panneau impossibles à construire : "
                        + "l'objet reste dans le panneau mais n'est pas dessiné", e);
            }
            return new Shown(id, uuid, item, null, null);
        }
    }

    private void send(Player player, Object packet) {
        if (packet == null) {
            return;
        }
        try {
            packets.send(player, packet);
        } catch (RuntimeException | LinkageError e) {
            if (!failureLogged) {
                failureLogged = true;
                plugin.getLogger().log(Level.WARNING, "Envoi d'un objet de panneau impossible", e);
            }
        }
    }

    /** Joueurs qui ont ce chunk. */
    private static Collection<Player> viewers(World world, int chunkX, int chunkZ) {
        try {
            return world.getPlayersSeeingChunk(chunkX, chunkZ);
        } catch (RuntimeException e) {
            // Liste du chunk modifiée par un autre thread pendant la lecture : les joueurs assez proches à la place.
            // Celui qui n'a pas encore le chunk recevra l'objet avec lui (même numéro, il le remplace).
            List<Player> players = new ArrayList<>();
            int range = Bukkit.getViewDistance() + 1;
            for (Player player : new ArrayList<>(world.getPlayers())) {
                Location location = player.getLocation();
                if (Math.abs((location.getBlockX() >> 4) - chunkX) <= range
                        && Math.abs((location.getBlockZ() >> 4) - chunkZ) <= range) {
                    players.add(player);
                }
            }
            return players;
        }
    }
}
