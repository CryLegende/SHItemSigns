package org.Cry_Legende.sHItemSigns;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.logging.Level;

/**
 * Les objets gardés dans les données du panneau (PDC du bloc, sauvegardé avec le chunk) : une entrée par face occupée,
 * {@code shitemsigns:front} et {@code shitemsigns:back}, avec l'objet, la transformation et l'orientation de son
 * item_display. Le serveur retire ces données de tout ce qu'il envoie aux joueurs sur le panneau.
 * Toujours appelé sur le thread du chunk du panneau, avec l'état vivant du bloc ({@code getState(false)}).
 */
final class SignStore {

    private final Plugin plugin;
    private final NamespacedKey front;
    private final NamespacedKey back;
    private final NamespacedKey item;
    private final NamespacedKey transformation;
    private final NamespacedKey yaw;
    private final NamespacedKey pitch;

    SignStore(Plugin plugin) {
        this.plugin = plugin;
        this.front = new NamespacedKey(plugin, "front");
        this.back = new NamespacedKey(plugin, "back");
        this.item = new NamespacedKey(plugin, "item");
        this.transformation = new NamespacedKey(plugin, "transformation");
        this.yaw = new NamespacedKey(plugin, "yaw");
        this.pitch = new NamespacedKey(plugin, "pitch");
    }

    private NamespacedKey key(Side side) {
        return side == Side.BACK ? back : front;
    }

    boolean has(Sign sign, Side side) {
        return sign.getPersistentDataContainer().has(key(side));
    }

    boolean hasAny(Sign sign) {
        PersistentDataContainer data = sign.getPersistentDataContainer();
        return data.has(front) || data.has(back);
    }

    /** Objet de cette face, ou null. Une entrée illisible est signalée et laissée telle quelle. */
    SignItem get(Sign sign, Side side) {
        PersistentDataContainer face = sign.getPersistentDataContainer().get(key(side), PersistentDataType.TAG_CONTAINER);
        if (face == null) {
            return null;
        }
        try {
            byte[] bytes = face.get(item, PersistentDataType.BYTE_ARRAY);
            List<Float> t = face.get(transformation, PersistentDataType.LIST.floats());
            if (bytes == null || t == null || t.size() != 14) {
                throw new IllegalArgumentException("entrée incomplète");
            }
            ItemStack stack = ItemStack.deserializeBytes(bytes);
            if (stack.isEmpty()) {
                throw new IllegalArgumentException("objet vide");
            }
            Transformation shape = new Transformation(
                    new Vector3f(t.get(0), t.get(1), t.get(2)),
                    new Quaternionf(t.get(3), t.get(4), t.get(5), t.get(6)),
                    new Vector3f(t.get(7), t.get(8), t.get(9)),
                    new Quaternionf(t.get(10), t.get(11), t.get(12), t.get(13)));
            return new SignItem(stack, shape, face.getOrDefault(yaw, PersistentDataType.FLOAT, 0f),
                    face.getOrDefault(pitch, PersistentDataType.FLOAT, 0f));
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Objet illisible sur le panneau " + sign.getWorld().getName() + " "
                    + sign.getX() + " " + sign.getY() + " " + sign.getZ() + " (" + side + "), laissé tel quel", e);
            return null;
        }
    }

    /** Range l'objet sur cette face et marque le chunk à sauvegarder. */
    void set(Sign sign, Side side, SignItem value) {
        PersistentDataContainer data = sign.getPersistentDataContainer();
        PersistentDataContainer face = data.getAdapterContext().newPersistentDataContainer();
        Transformation t = value.transformation();
        Vector3f tr = t.getTranslation();
        Quaternionf left = t.getLeftRotation();
        Vector3f scale = t.getScale();
        Quaternionf right = t.getRightRotation();
        face.set(item, PersistentDataType.BYTE_ARRAY, value.item().serializeAsBytes());
        face.set(transformation, PersistentDataType.LIST.floats(), List.of(tr.x, tr.y, tr.z,
                left.x, left.y, left.z, left.w, scale.x, scale.y, scale.z, right.x, right.y, right.z, right.w));
        face.set(yaw, PersistentDataType.FLOAT, value.yaw());
        if (value.pitch() != 0f) {
            face.set(pitch, PersistentDataType.FLOAT, value.pitch());
        }
        data.set(key(side), PersistentDataType.TAG_CONTAINER, face);
        sign.update(true, false);
    }

    /** Vide cette face. Rend vrai si elle portait un objet. */
    boolean remove(Sign sign, Side side) {
        PersistentDataContainer data = sign.getPersistentDataContainer();
        if (!data.has(key(side))) {
            return false;
        }
        data.remove(key(side));
        sign.update(true, false);
        return true;
    }
}
