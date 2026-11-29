package org.Cry_Legende.sHItemSigns;

import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Un objet posé sur une face de panneau, tel que le panneau le garde : l'objet (un exemplaire), la transformation de
 * son item_display et l'orientation de celui-ci. L'item_display est au centre du bloc du panneau.
 */
record SignItem(ItemStack item, Transformation transformation, float yaw, float pitch) {

    SignItem {
        item = item.clone();
        transformation = positiveZeros(transformation);
    }

    /** Copie de l'objet, qui peut être donnée ou lâchée. */
    ItemStack stack() {
        return item.clone();
    }

    /**
     * Même transformation avec des zéros positifs. Une rotation construite sur un axe sans angle donne des -0, que le
     * client dessine comme des 0 mais qui font envoyer la rotation à chaque joueur au lieu de la valeur par défaut ;
     * une entité sauvegardée puis rechargée les avait déjà perdus.
     */
    private static Transformation positiveZeros(Transformation t) {
        Vector3f tr = t.getTranslation();
        Quaternionf left = t.getLeftRotation();
        Vector3f scale = t.getScale();
        Quaternionf right = t.getRightRotation();
        return new Transformation(
                new Vector3f(tr.x + 0f, tr.y + 0f, tr.z + 0f),
                new Quaternionf(left.x + 0f, left.y + 0f, left.z + 0f, left.w + 0f),
                new Vector3f(scale.x + 0f, scale.y + 0f, scale.z + 0f),
                new Quaternionf(right.x + 0f, right.y + 0f, right.z + 0f, right.w + 0f));
    }
}
