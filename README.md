<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHItemSigns

*Poser un objet sur un panneau, en 3D, et le reprendre d'un clic.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Poser un objet sur un panneau, en 3D, et le reprendre d'un clic.

| Action | Comment |
|---|---|
| **Poser** | clic droit sur la face vide d'un panneau avec un objet en main : un exemplaire est posé, en 3D |
| **Reprendre** | clic gauche sur la face : l'objet revient dans l'inventaire (le reste est posé sur le joueur, à son nom, si l'inventaire est plein) |
| **Cirer** | rayon de miel sur une face occupée : plus personne n'y pose ni n'y reprend d'objet |
| **Retirer la cire** | clic droit avec une hache sur un panneau ciré (la hache perd un point de solidité) |

Panneaux sur pied, muraux et suspendus (au plafond ou au mur), les deux faces. La face visée est celle que le jeu choisit pour écrire : le côté où se tient le joueur. Un panneau mural ne prend d'objet que devant ; un objet resté derrière (côté mur) se reprend depuis l'avant. Une face qui porte du texte ne prend pas d'objet, et accroupi le clic droit garde son effet normal.

Quand le panneau est cassé (à la main, par une explosion, le feu, décroché parce que le bloc qui le tient est retiré ou tiré par un piston, recouvert par un arbre qui pousse), ses objets tombent au sol, une seule fois. Une charge de vent ne casse pas le panneau : ses objets y restent. Enlevé au BuildStick (SHWorldEditJoueur), ses objets vont à celui qui l'enlève. Un panneau qui disparaît sans être cassé (WorldEdit, plugin qui change le bloc) emporte son objet avec ses données. Aucun objet ne peut rester en l'air sans panneau.

Utilisé sur : **Opale**.

## Protections

Poser demande de pouvoir construire, reprendre de pouvoir casser (casser le panneau rendrait l'objet de toute façon).

- **SuperiorSkyblock2** : permission d'île `BUILD` pour poser, `BREAK` pour reprendre (membres et coop par défaut, réglable par l'île). Dans le monde des îles, hors de toute île : refusé. L'île du spawn suit les régions WorldGuard.
- **WorldGuard** : il faut pouvoir construire dans la région (membre, flag `build`, contournement WorldGuard). Un clic déjà refusé par une région ou une île garde le message de celle-ci.
- **Mode aventure** : refusé.
- `shitemsigns.bypass` passe outre.

## Comment c'est fait

- **Données** : l'objet est gardé dans les données du panneau (PDC du bloc, sauvegardé avec le chunk) : `shitemsigns:front` / `shitemsigns:back`, avec l'objet, la transformation et l'orientation de son affichage. Rien en base, rien dans un fichier, rien à perdre en cas d'arrêt brutal. Le serveur retire ces données de tout ce qu'il envoie aux joueurs sur le panneau.
- **Affichage** : un `item_display` au centre du bloc, qui n'existe que chez les joueurs. Il est envoyé par paquets avec le chunk (`PlayerChunkLoadEvent`), retiré quand le joueur oublie le chunk (`PlayerChunkUnloadEvent`), envoyé ou retiré chez ceux qui ont le chunk quand un objet est posé ou repris. Chaque face garde le même numéro d'entité tant que son chunk est chargé : un renvoi remplace l'objet au lieu d'en ajouter un.
- **Serveur** : aucune entité à faire vivre, suivre ni sauvegarder, aucune tâche répétée. Au chargement d'un chunk, ses panneaux occupés entrent dans un petit index (un test de type de bloc par bloc à données) ; à l'envoi d'un chunk à un joueur, une simple lecture de cet index. Si la liste des blocs à données d'un chunk vient de changer sur le fil d'une autre région pendant la lecture, la lecture est reprise quelques ticks plus tard sur le fil de la région du chunk (jusqu'à six essais, un seul avertissement si tous échouent) ; ceux qui ont déjà le chunk reçoivent alors les objets. Un panneau retiré sans événement sort de l'index au prochain envoi de son chunk. Les écouteurs tournent sur plusieurs threads à la fois : index concurrent, un verrou par chunk.
- **Murs** : un objet qu'un mur cache au joueur reste chez lui sans être dessiné, et revient avant qu'il passe le coin (notre DivineMC, 213 et suivantes, dit ce que les murs cachent). Un réglage le coupe pour tous les plugins à la fois : `raytrace-entity-culling` dans `divinemc.yml`.
- **Réseau** : exactement les paquets qu'envoyait une vraie entité qui arrive à portée (ajout + données en un seul paquet groupé, construits par le serveur à partir d'un `item_display` jamais ajouté au monde), sans les renvois de position que le jeu fait pour les entités immobiles. Un objet trop lourd (livre écrit, boîte de shulker remplie...) est refusé (`taille-max-objet`), puisque chaque joueur qui reçoit le chunk le reçoit en entier.
- **Client** : chaque objet a une boîte de culling (1 × 1 bloc, que le client agrandit encore d'un demi-bloc) et une distance d'affichage (32 blocs par défaut). Il n'est dessiné que s'il est à l'écran.
- **Doublons impossibles** : poser, reprendre et lâcher se font dans l'événement, sur le thread du chunk, dans le même tick : la face est vidée avant que l'objet soit rendu ou lâché. Un double clic ou deux joueurs sur la même face voient la face déjà occupée, ou déjà vide. L'objet quitte la main (ou le panneau) avant d'être dessiné (ou effacé) : un affichage qui échoue ne peut ni le doubler ni le perdre. Un panneau posé ne porte jamais d'objet (la copie d'un bloc en créatif emporterait ses données).
- **Objets en entités** : ceux de SHItemSigns 1.x (`shitemsigns:side`) et d'InteractiveSigns (`minecraft:interactivesigns.front` / `.back`), de vraies entités, sont rangés dans leur panneau au chargement de leur chunk, même des jours plus tard : objet, transformation et orientation recopiés, puis l'entité est retirée. Celui dont le panneau n'existe plus est supprimé.

## Dépendances

- Optionnelles : `WorldGuard`, `SuperiorSkyblock2`, `SHWorldEditJoueur`

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shitemsigns reload` | — | Recharge `config.yml` et `messages.yml` ; si un fichier est illisible, l'ancienne configuration reste active. | `shitemsigns.admin.reload` |
| `/shitemsigns clear [rayon]` | — | Reprend les objets des panneaux autour de soi (rayon 1 par défaut, 16 au plus) et les met dans son inventaire. | `shitemsigns.admin.clear` |

`reload` fonctionne depuis la console.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shitemsigns.use` | Poser et reprendre des objets. | `true` |
| `shitemsigns.bypass` | Poser et reprendre malgré les protections d'île et de région. | `op` |
| `shitemsigns.admin` | Toutes les sous-commandes de `/shitemsigns` (parent de `shitemsigns.admin.<sous-commande>`). | `op` |
| `shitemsigns.admin.reload` | `/shitemsigns reload`. | `op` |
| `shitemsigns.admin.clear` | `/shitemsigns clear`. | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHItemSigns/
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

`config.yml` contient la distance d'affichage, la taille maximale d'un objet et les sons ; `messages.yml` tous les textes. Les clés sont expliquées en commentaire.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`. WorldGuard 7.0.20, SuperiorSkyblock2 et SHWorldEditJoueur 1.4 sont facultatifs.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
