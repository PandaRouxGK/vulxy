# Spécification des fluides Voxy (Vulkan)

Base : `DefaultFluidRenderer` de Sodium 0.9.4 (mc26.4) décompilé, comparé aux règles
vanilla. Options Sodium par défaut : `hiddenFluidCulling = true`,
`improvedFluidShaping = false` (algorithme de coins simple).

On repart de zéro. Les anciens correctifs non commités de `vulxy/` restent une
référence, pas une base de code.

## 1. Règles Sodium (référence)

### Hauteur d'un échantillon

- Si le même fluide est au-dessus : `1.0` (le bloc est plein sous l'eau/lave).
- Sinon, même fluide : `ownHeight = (8 - level) / 9` (source = 8/9, fluide qui coule = 7/9...).
- Autre bloc non solide (air, autre fluide) : `0.0`.
- Bloc solide : `-1.0` (ignoré).

Correction par rapport à l'ancienne doc : l'air n'est **pas** ignoré. Il compte
comme `0.0` avec un poids de 1, donc il tire le coin vers le bas. Un autre fluide
non solide compte aussi `0.0`. Seul un bloc solide est ignoré.

### Hauteur d'un coin

Pour chaque coin, on additionne l'échantillon du bloc lui-même, les deux voisins
d'arête et le voisin diagonal :
- échantillon `>= 0.8` → `sample * 10`, compteur `+10` ;
- échantillon `>= 0` → `sample`, compteur `+1` ;
- échantillon négatif → ignoré ;
- si l'échantillon du bloc ou un échantillon voisin vaut `>= 1.0`, le coin vaut
  `1.0` ;
- sinon `coin = somme / compteur`.

### Géométrie par bloc

- **Top** : quad à 4 coins, abaissé de `0.001`. Hauteur du bloc `1.0` → 4 coins à `1.0`.
  Coins non alignés → quad non aligné (diagonale selon la pente).
- **Côtés** : seulement si le voisin n'est pas le même fluide et n'occulte pas.
  De `yOffset` (0 ou `0.001` si le dessous est visible) jusqu'à `max(coin1, coin2)`,
  retrait horizontal de `0.001`, dessinés recto-verso.
- **Dessous** : seulement si le bloc dessous n'est pas le même fluide et est
  visible, à `yOffset`, sprite still.
- **Culling** : pas de face entre deux blocs du même fluide ; un bloc plein ou
  occultant cache la face. `hiddenFluidCulling` peut retirer le top d'une source
  entourée.
- **Couleur/lumière** : couleur d'eau du biome, lumière douce pour l'eau avec AO
  sinon plate (`flatLighter`). Brillance : top `1.0`, côté axe Z `0.8`, axe X `0.6`.

### Textures et animation

- **Top** : flux nul → sprite `still`, UV `0..1`. Flux non nul → sprite `flowing`,
  UV tournées selon la direction du flux (`atan2(vz, vx) - pi/2`, `sin/cos * 0.25`
  autour de `0.5`).
- **Côtés** : sprite `flowing` (ou `overlay`), `u = 0.5` en haut, `u = 0` en bas ;
  `v = sprite.getV((1 - coin) * 0.5)` en haut, `v = sprite.getV(0.5)` en bas.
- **Dessous** : sprite `still`.
- Still et flowing sont deux feuilles animées : les deux doivent être enregistrées
  et re-bakées si leur frame change.

## 2. Stockage dans le voxel

Un voxel Voxy = 64 bits : bits 0..26 libres, 27..46 id de bloc, 47..55 biome,
56..63 lumière.

- **Bits 0..7** : hauteur de la surface du fluide dans la cellule LOD, en
  neuvièmes de bloc depuis le bas de la cellule. `0` = pas de fluide. Max = 16
  blocs × 9 = 144 → tient sur 8 bits.
- Cette valeur est la surface **la plus haute à l'intérieur de la cellule**
  (pas la hauteur « pleine » due à l'eau au-dessus).
  - Niveau 0 : `ownHeight` de l'état de fluide, en neuvièmes (`(8 - level)` ;
    source = 8, fluide qui coule = 7...).
  - Mip : `surface(parent) = max(childYOffset + surface(child))` sur les enfants
    fluides ; les enfants non fluides ne votent pas. `childYOffset` = 0 en bas,
    `9 × tailleEnfant` en haut.
  - Le bit de surface n'est gardé que si le bloc gagnant du mip est un fluide
    (même règle que le choix du bloc par opacité). Un mix sol/eau dans une cellule
    grossière reste du sol : la surface d'eau y est perdue (limite connue du mip,
    à traiter plus tard si besoin).
- Le type de fluide (eau, lave, autre) vient du modèle du bloc gagnant, pas du
  voxel.
- **Infos par modèle** (`Mapper.StateEntry`, `ModelFactory`) : hauteur propre en
  neuvièmes et type de fluide, exposés au mesher.

L'état « même fluide au-dessus » se calcule au mesher avec `fluidMasks` (cellule
au-dessus dans la section ; à `y = 31`, avec la face +Y de la section voisine).
Si c'est vrai, la hauteur effective de la cellule vaut la hauteur complète de la
cellule (Sodium : `1.0`) et tous ses coins sont pleins ; sa face top n'est pas
émise (le voisin du dessus est du même fluide).

## 3. Format des quads fluides

Un quad fluide fait toujours **1 × 1 cellule** : jamais fusionné avec un voisin.
Ses bits `3..10` (taille), `42..45` et `63` (13 bits) portent l'index du
descripteur fluide dans la section.

Le descripteur est un mot de 64 bits ajouté à la fin de la géométrie de la
section (après les 8 flux de quads existants), un par quad fluide :

| bits | contenu |
| --- | --- |
| 0..11 | drop du coin 0, en 1/128 de bloc (0..2048 pour 16 blocs) |
| 12..23 | drop du coin 1 |
| 24..35 | drop du coin 2 |
| 36..47 | drop du coin 3 |
| 48..55 | direction du flux (réservé, phase 2) |
| 56..63 | flags (réservé) |

`drop = hauteur du haut de cellule − hauteur du coin`, en blocs, arrondi en
1/128 de bloc. Les slots de coin suivent l'ordre `cornerId` du quad :
0=(0,0), 1=(0,1), 2=(1,0), 3=(1,1). Pour une face latérale, seuls les deux coins
du bord haut sont remplis (le reste à 0) ; pour une face du dessous, tout est à 0.
Résolution : 0.0078 bloc à tous les niveaux, très en dessous du pixel.

Limite : 8192 descripteurs par section (13 bits). Au-delà (cas pathologique), le
mesher journalise un avertissement et écrit des quads plats (drop 0).

### Géométrie de la section

- `BuiltSection.offsets` passe à 9 entrées : `offsets[8]` = fin des 8 flux de
  quads. `geometryBuffer.size = (offsets[8] + nbDescripteurs) * 8`.
- Les gestionnaires (basic, async, VK) écrivent le dernier compteur comme
  `offsets[8] - offsets[7]` et allouent la taille totale.
- Base des descripteurs d'une section = `geometryPtr + offsets[0] + somme des 8
  compteurs` = `geometryPtr + offsets[8]`, en unités de 8 octets (quad).

### Passage au shader

`positionBuffer` passe de `uvec2` à `uvec4` :
- `xy` = position brute de section (inchangé) ;
- `z` = base des descripteurs de la section, en unités de 8 octets ;
- `w` = réservé (0).

`cmdgen.comp` écrit `z = extractQuadStart(meta) + somme des compteurs de meta.b`.
`quads3.vert` lit `positionBuffer[BASE_INSTANCE].z` et le descripteur via
`quadData[baseFluide + index]` (même SSBO de quads, aucun binding en plus).
Le buffer de position passe à 16 octets par entrée (VK et GL).

## 4. Mesher fluide (RenderDataFactory)

- Conserver les masques `fluidMasks`/`opaqueMasks` pour décider quelles faces
  existent (même fluide → pas de face ; occultant → pas de face).
- Pour chaque cellule fluide exposée, calculer sa hauteur effective (surface
  stockée, ou hauteur complète si même fluide au-dessus) puis ses 4 coins avec
  la règle Sodium, à l'échelle de la cellule :
  - échantillon d'une cellule : même fluide → hauteur effective / hauteur cellule ;
    autre non solide (air, autre fluide) → 0 ; solide → ignoré (-1) ;
  - poids ×10 si `>= 0.8`, ×1 si `>= 0`, ignoré si négatif ;
  - si la cellule ou un voisin vaut `>= 1.0`, le coin vaut `1.0` ;
  - sinon moyenne pondérée.
- Les coins ont besoin d'un halo d'une cellule autour de la cellule (voisins
  d'arête et diagonal), y compris **à travers les bords de section** (sections
  voisines et diagonales, et section au-dessus pour `y = 31`). Ne pas ignorer les
  voisins hors section comme l'ancien code : sinon couture visible aux bords.
- Pour chaque face fluide émise, écrire un descripteur avec les drops des coins
  (top : 4 coins ; côté : 2 coins du bord haut ; dessous : 0) et mettre son index
  dans les 13 bits du quad.
- Ne plus fusionner les quads fluides : émettre explicitement 1 × 1 par cellule
  (ne pas passer par la fusion du `ScanMesher2D`), pour que les coins restent
  exacts et que les bits de taille soient libres.
- Pas de marge de croissance au niveau 0. Aux niveaux éloignés, garder au plus
  un petit chevauchement en blocs (0.02 bloc, vertical seulement pour les côtés)
  uniquement pour masquer une fissure sous-pixel entre deux niveaux LOD ; le
  documenter comme tel.

## 5. Shaders et rendu

- `quad_util.glsl` : `setupQuad` détecte un quad fluide via le modèle, force la
  taille à 1 cellule, lit le descripteur dans le SSBO de quads et stocke les
  drops. `getQuadCornerPos` :
  - top : `y -= drop(cornerId) / 128.0` ;
  - côté : uniquement les coins du bord haut, `y -= drop(cornerId) / 128.0` ;
  - dessous : rien.
  Les drops sont des distances en blocs, jamais multipliées par `lodScale`.
- UV : tiling par bloc conservé (le fragment shader répète via `fract`). Les côtés
  prennent le sprite flowing et suivent la hauteur des coins comme Sodium
  (v en haut selon le coin, v = 0.5 en bas). Le top utilise still ; la rotation
  du flowing par la direction du flux est la phase 2 (champ réservé du
  descripteur).
- Rendu translucide : chaque couche se mélange (le stencil « un seul mélange par
  pixel » disparaît), l'écriture de profondeur reste active, tri du loin au proche
  conservé. Pas de hack d'alpha opaque sur les côtés sans mesure : vérifier
  d'abord si le double mélange d'un coin vertical se voit encore sans chevauchement.
- Pas de double dessin dans la zone vanilla : garder le rejet `vanillaBox`.
- Supprimer les constantes fixes de chute (0.125 / 1.125), `FLUID_EDGE_EPSILON`
  en cellules, l'extension basse, les bits de taille détournés et le marqueur
  debug dans le bit 63 (les bits servent maintenant à l'index du descripteur).
  Les options de debug deviennent des `#define` dédiés, sans partager de bits
  avec les données.
- Animation : enregistrer les sprites still et flowing, et re-baker chaque modèle
  concerné une fois par frame (pas seulement le premier).

## 6. Découpage du travail

1. Données : `Mapper.StateEntry` (hauteur + type), `Mipper` + `WorldVoxilizedSectionMipper`
   (surface en bits 0..7).
2. Mesher : coins Sodium avec halo de sections, descripteurs, quads non fusionnés,
   `BuiltSection.offsets[8]`, gestionnaires de géométrie.
3. Passage shader : `positionBuffer` uvec4, `cmdgen`, `quad_util` (lecture
   descripteur, position des coins), suppression des anciens correctifs.
4. Rendu : mélange par couche, profondeur, `vanillaBox`, UV côtés.
5. Modèles : sprites still + flowing et animation par modèle.
6. Tests en jeu : source entourée de 4 eaux qui coulent (pyramide), colonne
   `(269, 99..115, -76)` (pas de ligne à y = 96, top en croix, deux couches dans
   la mer), vue depuis `(269.5, 100, -130)` avec distance de rendu 2, animation
   des côtés, coutures aux bords de section et entre niveaux LOD, frontière
   vanilla/LOD.
