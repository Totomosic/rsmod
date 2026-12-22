# LocalScape named item art audit (revision 233)

Scope: LocalScape `19f913bc` and RSMod `f8e4bd3d`, before the expanded pack. Checked the actual rev233 object-group index, RSMod object symbols/builders/editors, LocalScape's weapon descriptions and client overrides, and the rev243 donor (OpenRS2 2806). This is an audit of local item substitutions, not a claim that the older game reproduces every modern weapon mechanic.

| Local identity | Previously displayed | Action |
| --- | --- | --- |
| Zorya's tome, 34725 / 34727 | Sanguinesti inventory/worn model, stance and cast effects | Weapon backport, including projectile. |
| Ascension crossbows, 28688 / 28687 | Loaded / empty ornamented toxic blowpipe with dart effects | Weapon backport, including projectile; retain local inventory IDs. |
| Obligator, 34715 / 34717 | Swift blade without the first pack. That pack already provides charged/uncharged meshes and animations. | Keep first-pack compatibility. Its remaining sound mismatch is independent. |
| **Ascension shards, 34669** | Existing shard 37961, inventory camera 1032 / 700 / 54 / −1 / −1. | Expanded pack only: donor item 34669 uses **62111**, camera **1800 / 414 / 1944 / 3 / 0** (zoom / X rotation / Y rotation / X offset / Y offset). |

The original graphics-only substitution for shards is documented in `ArchiveWeaponConfigs.kt`. Donor item 34669 has one stackable appearance, no count variants, worn meshes or combat effects. Its model uses its own free rev233 group (archive 7, group 62111, file 0); no preexisting group is replaced. The type-3 mesh has 35 vertices, 54 faces, no texture faces and no external face texture dependency. Model length: 429 bytes; SHA-256: `ef893a724829f14947679bd6e86779a53056deba5e46a670839ec35f96da6a82`. No donor data ships in Git.

## Coverage and exclusions

- Every one of the 31,172 rev233 object IDs already exists in the project's symbol table. The only six extra symbols are the five Archivist item records above (two Obligators, two tomes, one shard) plus 65534, an internal graphic-only transform template. Bank placeholder records are not temporary artwork.
- Checked source-defined item names and model assignments plus previously existing IDs edited by content. Ascension crossbows are the additional named substitution hidden behind a native item's IDs (`ToxicBlowpipeConfigs.kt`), not two absent object records. The base already contains independent item records for Eye of ayak, Sulphur blades, Tonalztics of ralos, surge potions and all implemented scythe cosmetics. Ayak uses native cast, travel and impact graphics. No asset backport was identified for those items.
- Two deliberate **combat-only proxies**: `api/config/.../editors/ObjEdits.kt` explicitly puts Necklace of rupture bonuses on the existing Necklace of anguish, and seeking-arrow bonuses on normal dragon arrows (also documented in LocalScape's `features.md`). The items keep their own names and art. Do not silently reskin every genuine anguish or dragon-arrow stack. Adding the separate donor objects (33639 and 33595 respectively) would be a different change.
- Generic native animations shared between weapons, unlimited-charge training rules, transform templates, missing mechanics, and NPC scenery are not named item graphics substitutions.

## Shard verification

With the unmodified base, and separately with only the older Obligator marker, the production item builder and rev233 wire encoder produced the original 37961 model and camera. With both valid expanded-pack markers, they produced 62111 with the donor camera. RuneLite 1.11.19's item/model decoders and inventory sprite renderer produced a nonempty, distinct icon from the actual model: 284 opaque pixels vs 29 in the fallback, ARGB array hashes ac233334 vs 714c7656 (quantity one, no outline or shadow). All three cases retained ID 34669, name, stackability, 1000 cost and no wearable models. This is offline decode/render coverage, not a live screenshot. The companion importer validates the model before enabling these settings; do not activate the marker manually.
