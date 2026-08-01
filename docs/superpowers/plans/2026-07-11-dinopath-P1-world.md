# P1 — World Layer: Detailed Implementation Plan

> **For agentic workers:** This is a phase plan within the DinoPath port (master plan: `2026-07-11-dinopath-port-plan.md`). Each task = failing test/verify → minimal impl → passing test/verify → commit (`feat(p1): …` / `test(p1): …`). Tasks are roughly sorted by dependency; run them in order. Where the plan says "JUnit" the test is pure + off-game; where it says "IN-GAME VERIFICATION" it must be done in a live 1.8.9 client.

**Goal:** Build the P1 World layer — the `com.dino.world` package that wraps the real MC 1.8.9 client world into a `World` interface (`CacheSyncWorld`) with `BlockInfo` (pathfinding semantics derived from MC blocks), raycast, pruned interactable list, block-update settled-event system, and the `BotProxy` adapter read surface.

---

## Reference files

| What | Path |
|---|---|
| Master plan + interface contract | `C:\Users\JasonZ\DinoPath\docs\superpowers\plans\2026-07-11-dinopath-port-plan.md` |
| Spec (esp. sections 5.2, 5.6, 5.7) | `C:\Users\JasonZ\DinoPath\docs\superpowers\specs\2026-07-11-dinopath-port-design.md` |
| World interface (TS) | `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\worldInterface.ts` |
| CacheWorld + BlockInfo (TS) | `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\cacheWorld.ts` |
| Interactable list (TS) | `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\interactable.ts` |
| Utils (TS) | `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\utils.ts` |
| Index / barrel (TS) | `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\index.ts` |
| Block events (TS) | `C:\Users\JasonZ\mcpf-src\src\customBlockEvents.ts` |
| Types (TS) | `C:\Users\JasonZ\mcpf-src\src\types.ts` |

---

## Interface contract (P1 section, from master plan)

```java
// — com.dino.world.World —
public interface World {
  int minY();
  RayType raycast(Vec3d from, Vec3d dir, double range,
                  java.util.function.Predicate<Object> matcher);
  Object getBlock(Vec3d pos);
  BlockInfo getBlockInfo(Vec3d pos);
  Integer getBlockStateId(Vec3d pos);
  void cleanup();
}

// — com.dino.world.BlockInfo —
public class BlockInfo {
  public boolean replaceable, canFall, walkthrough, safe, physical,
                 liquid, climbable, openable, solidFull, additionalLoaded;
  public double height, dY;
  public int type;
  public Vec3d position;
  public boolean isInvalid();
  public boolean waterAround();
  public boolean fallBlockOver();
  public AABB[] getBBs();
  public void loadAdditionalInfo(Movement m);
  public static void init();
  public static BlockInfo fromBlock(Object b);
  public static BlockInfo SOLID(Vec3d p), AIR(Vec3d p),
                           WATER(Vec3d p), REPLACEABLE(Vec3d p);
  /* static Set<Integer> climbables, liquids, waters, replaceables,
     carpets, fences, scaffoldingBlockItems, blocksToAvoid,
     blocksCantBreak, gravityBlocks, openable, interactableBlocks,
     mlgItems; */
}

// — com.dino.world.CacheSyncWorld —
public class CacheSyncWorld implements World {
  public CacheSyncWorld(BotProxy bot);
}

// — com.dino.compat.BotProxy (P1 read surface only) —
public class BotProxy {
  public Vec3d position();
  public Vec3d velocity();
  public double yaw();
  public double pitch();
  public boolean onGround();
  public double height();
  public boolean isInWater();
  // P1 stubs (return null / do nothing):
  public void setControl(String k, boolean v);
  public boolean getControl(String k);
  public void clearControls();
  public void look(double yaw, double pitch);
  public void lookAt(Vec3d v, boolean force);
  public MovingObjectPosition raycast(Vec3d from, Vec3d dir, double range);
  public World world();
  public PathingUtil pathingUtil();
  public EntityPlayerSP player();
}
```

---

## TASK 1.1 — BotProxy (read surface only)

**Source:** `src/types.ts` (Bot is the interface), `src/mineflayer-specific/world/cacheWorld.ts` (usage pattern). The BotProxy is a new adapter, not a straight port; it wraps `Minecraft.getMinecraft()`.

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\compat\BotProxy.java`

**Goal:** Single facade over `Minecraft.getMinecraft().thePlayer` for the read-only properties listed in the contract. The constructor takes no arguments; it resolves the player from the static `Minecraft` singleton each call (safe on the client thread).

**Signature (from contract):**
```java
public class BotProxy {
  public Vec3d position();      // player.posX, posY, posZ → new Vec3d
  public Vec3d velocity();      // player.motionX, motionY, motionZ → new Vec3d
  public double yaw();          // player.rotationYaw
  public double pitch();        // player.rotationPitch
  public boolean onGround();    // player.onGround
  public double height();       // player.height (0.6f in 1.8.9)
  public boolean isInWater();   // player.isInWater()
  // P1 stubs — non-functional, return defaults:
  public void setControl(String k, boolean v);          // no-op
  public boolean getControl(String k);                  // return false
  public void clearControls();                          // no-op
  public void look(double yaw, double pitch);           // no-op
  public void lookAt(Vec3d v, boolean force);           // no-op
  public MovingObjectPosition raycast(Vec3d from, Vec3d dir, double range); // null
  public World world();                                 // null
  public PathingUtil pathingUtil();                     // null
  public EntityPlayerSP player();                       // Minecraft.getMinecraft().thePlayer
}
```

**1.8.9 adaptations:**
- `Minecraft.getMinecraft().thePlayer` returns `EntityPlayerSP` (extends `EntityLivingBase`).
- `player.motionX/Y/Z` exist in 1.8.9 (they're public fields on `Entity`).
- `player.height` returns 0.6f in 1.8.9 (player width 0.6, height 1.8).
- The P1 stubs will be filled in during P4 when KeyBinding actuation is added.
- `BotProxy` is a POJO with no state; it reads the live player each call. No caching.

**Test strategy:** IN-GAME VERIFICATION. Spawn the player at a known position, instantiate `BotProxy`, assert `position()` matches `thePlayer.posX/Y/Z`, velocity matches, onGround matches. Can be verified via a debug command or a temporary test harness.

**Steps:**
1. [ ] Create `BotProxy.java` with all read-surface methods delegating to `Minecraft.getMinecraft().thePlayer`.
2. [ ] Add P1 stubs (empty method bodies returning null/false/no-op).
3. [ ] Compile (`./gradlew build`).
4. [ ] Verify in-game: add a temporary `/dinopath-debug` command that prints `BotProxy.position()` to chat. Enter world, confirm output matches F3 pos.
5. [ ] Commit `feat(p1): BotProxy read surface + P1 stubs`.

---

## TASK 1.2 — World interface + RayType

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\worldInterface.ts`, `C:\Users\JasonZ\mcpf-src\src\types.ts` (RayType, BlockFace).

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\World.java`
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\RayType.java`
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\RayTypeIteration.java`

**World interface (exact contract):**
```java
public interface World {
  int minY();
  RayType raycast(Vec3d from, Vec3d dir, double range,
                  java.util.function.Predicate<Object> matcher);
  Object getBlock(Vec3d pos);
  BlockInfo getBlockInfo(Vec3d pos);
  Integer getBlockStateId(Vec3d pos);
  void cleanup();
}
```

**RayType class (from TS `RayType = { intersect: Vec3, face: BlockFace, iterations?: ... } & Block`):**
```java
public class RayType {
  public final Vec3d intersect;                          // hit position
  public final EnumFacing face;                          // BlockFace → EnumFacing
  public final List<RayTypeIteration> iterations;        // nullable, trace breadcrumbs
  public final Object block;                             // IBlockState at hit (TS "& Block")
  public final BlockPos blockPos;                        // position of hit block

  public RayType(Vec3d intersect, EnumFacing face, List<RayTypeIteration> iterations,
                 Object block, BlockPos blockPos);
}

public class RayTypeIteration {
  public final int x, y, z;
  public final int face;  // ordinal
  public RayTypeIteration(int x, int y, int z, int face);
}
```

**1.8.9 adaptations:**
- TS `BlockFace` is a prismarine enum (0-5 for -Y/+Y/-Z/+Z/-X/+X). Java `EnumFacing` has the same values: `DOWN=0, UP=1, NORTH=2, SOUTH=3, WEST=4, EAST=5`. Convert `EnumFacing.getIndex()` or `EnumFacing.ordinal()` to the prismarine face ordinal.
- `minY` returns 0 in 1.8.9 (the overworld min build height). For the Nether it's also 0. No dimension-based logic needed initially.
- `getBlock(Object)` returns `IBlockState` from `mc.theWorld.getBlockState(pos)`.
- `getBlockStateId(Object)` returns `Block.getIdFromBlock(state.getBlock()) << 4 | state.getBlock().getMetaFromState(state)`.
- `raycast` and `getBlockInfo` are fully implemented in later tasks; for now the interface is defined.

**Test strategy:** Compile-time only (interface definition). JUnit is not applicable for an interface. Verified by compilation of all other P1 code that implements/uses it.

**Steps:**
1. [ ] Create `World.java` with the 6 method signatures.
2. [ ] Create `RayType.java` with final fields and constructor.
3. [ ] Create `RayTypeIteration.java` with final fields and constructor.
4. [ ] Compile (`./gradlew build`).
5. [ ] Commit `feat(p1): World interface + RayType/RayTypeIteration`.

---

## TASK 1.3 — BlockInfo static sets/init (1.8.9 IDs)

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\cacheWorld.ts` (BlockInfo class, lines 17–43 static fields + `init()` method lines 84–212).

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\BlockInfo.java`

**Goal:** The static initialisation of all `Set<Integer>` fields. Instead of iterating `registry.blocksArray`, we hardcode the known 1.8.9 block ID values. The `init()` method is called once at mod construction time (`DinoPathMod`).

**Key porting table (prismarine registry → 1.8.9 Block.getIdFromBlock):**

| Set | TS population | 1.8.9 adaptation |
|---|---|---|
| `climbables` | `registry.blocksByName.ladder.id` | `Block.getIdFromBlock(Blocks.ladder)` |
| `liquids` | `water.id, lava.id, seagrass.id, kelp.id, ...` | `water.id, lava.id` (no seagrass/kelp in 1.8.9) |
| `waters` | `water.id, seagrass.id, kelp.id, ...` | `water.id` only |
| `replaceables` | `water.id, lava.id, air.id, cave_air.id, void_air.id, tall_grass.id, grass.id, seagrass.id, kelp.id, ...` | `air.id, water.id, lava.id, tall_grass.id`, no `cave_air`/`void_air`/seagrass/kelp |
| `gravityBlocks` | `sand.id, gravel.id` | `sand.id, gravel.id` — identical |
| `blocksToAvoid` | `fire.id, cobweb.id, web.id, lava.id` | `fire.id, Block.getIdFromBlock(Blocks.web).id` (cobweb=web), lava |
| `blocksCantBreak` | `block.diggable != null && !block.diggable` | `block.getBlockHardness(world, pos) < 0` — in `init()` we add known unbreakable IDs: bedrock, water, lava, end_portal, end_gateway, ... |
| `interactableBlocks` | from `Interactables` array | from pruned 1.8.9 Interactables list (see task 1.8) |
| `openable` | fence gates that are not iron | `Blocks.acacia_fence_gate, Blocks.birch_fence_gate, Blocks.dark_oak_fence_gate, Blocks.fence_gate, Blocks.jungle_fence_gate, Blocks.oak_fence_gate, Blocks.spruce_fence_gate` (all are non-iron in 1.8.9) |
| `carpets` | `shapes[0][4] < 0.1` | **Not populated in init()** — handled at runtime via `instanceof BlockCarpet` in `fromBlock()` |
| `fences` | `shapes[0][4] > 1` | **Not populated in init()** — handled at runtime via `instanceof BlockFence` in `fromBlock()` |
| `emptyBlocks` | `shapes.length === 0` | **Not populated in init()** — handled at runtime via `block.getCollisionBoundingBox(world, pos) == null` in `fromBlock()` |
| `scaffoldingBlockItems` | item IDs for dirt, cobblestone | `dirt, cobblestone` — same (these are block IDs used for scaffolding in TS) |
| `mlgItems` | (empty in TS) | empty |

**1.8.9 known block IDs (for hardcoded set population):**

| Block name | `Blocks.*` constant | ID |
|---|---|---|
| air | `Blocks.air` | 0 |
| stone | `Blocks.stone` | 1 |
| grass | `Blocks.grass` / `Blocks.tallgrass` | 2 / 31 |
| dirt | `Blocks.dirt` | 3 |
| cobblestone | `Blocks.cobblestone` | 4 |
| bedrock | `Blocks.bedrock` | 7 |
| water | `Blocks.water` / `Blocks.flowing_water` | 9 / 8 |
| lava | `Blocks.lava` / `Blocks.flowing_lava` | 11 / 10 |
| sand | `Blocks.sand` | 12 |
| gravel | `Blocks.gravel` | 13 |
| gold_ore | `Blocks.gold_ore` | 14 |
| iron_ore | `Blocks.iron_ore` | 15 |
| coal_ore | `Blocks.coal_ore` | 16 |
| log / planks | `Blocks.log` / `Blocks.planks` | 17 / 5 |
| leaves | `Blocks.leaves` / `Blocks.leaves2` | 18 / 161 |
| sponge | `Blocks.sponge` | 19 |
| glass | `Blocks.glass` | 20 |
| web | `Blocks.web` | 30 |
| tallgrass | `Blocks.tallgrass` | 31 |
| wool | `Blocks.wool` | 35 |
| flower / rose / dandelion | `Blocks.yellow_flower` / `Blocks.red_flower` | 37 / 38 |
| brown_mushroom / red_mushroom | `Blocks.brown_mushroom` / `Blocks.red_mushroom` | 39 / 40 |
| fire | `Blocks.fire` | 51 |
| ladder | `Blocks.ladder` | 65 |
| wall_sign | `Blocks.wall_sign` | 68 |
| wooden_door / iron_door | `Blocks.wooden_door` / `Blocks.iron_door` | 64 / 71 |
| redstone_ore | `Blocks.redstone_ore` / `Blocks.lit_redstone_ore` | 73 / 74 |
| snow_layer | `Blocks.snow_layer` | 78 |
| ice | `Blocks.ice` | 79 |
| fence (all types) | `Blocks.fence`, `Blocks.nether_brick_fence`, `Blocks.acacia_fence`, ... | 85, 113, ... |
| bedrock | `Blocks.bedrock` | 7 |
| portal | `Blocks.portal` | 90 |
| cake | `Blocks.cake` | 92 |
| repeater | `Blocks.unpowered_repeater` / `Blocks.powered_repeater` | 93 / 94 |
| trapdoor | `Blocks.trapdoor` | 96 |
| stone_button | `Blocks.stone_button` | 77 |
| wooden_button | `Blocks.wooden_button` | 143 |
| snow | `Blocks.snow` | 80 |
| fence_gate | `Blocks.fence_gate`, `Blocks.acacia_fence_gate`, `Blocks.birch_fence_gate`, etc. | 107, ... |
| end_portal_frame | `Blocks.end_portal_frame` | 120 |
| bedrock | `Blocks.bedrock` | 7 |
| end_portal | `Blocks.end_portal` | 119 |
| command_block | `Blocks.command_block` | 137 |
| carpet | `Blocks.carpet` | 171 |
| stained_glass / pane | various | 95 / 160 |

**Static fields:**
```java
public static final Set<Integer> interactableBlocks = new HashSet<>();
public static final Set<Integer> blocksCantBreak = new HashSet<>();
public static final Set<Integer> blocksToAvoid = new HashSet<>();
public static final Set<Integer> climbables = new HashSet<>();
public static final Set<Integer> carpets = new HashSet<>();       // populated in fromBlock
public static final Set<Integer> fences = new HashSet<>();        // populated in fromBlock
public static final Set<Integer> replaceables = new HashSet<>();
public static final Set<Integer> liquids = new HashSet<>();
public static final Set<Integer> waters = new HashSet<>();
public static final Set<Integer> gravityBlocks = new HashSet<>();
public static final Set<Integer> openable = new HashSet<>();
public static final Set<Integer> scaffoldingBlockItems = new HashSet<>();
public static final Set<Integer> mlgItems = new HashSet<>();
```

**Template block references (for SOLID/AIR/WATER/REPLACEABLE):**
```java
public static int soulsandId;
public static int substituteBlockStateId;  // = Block.getIdFromBlock(Blocks.dirt) << 4

// Synthetic block holders (used in static factory methods SOLID/AIR/WATER/REPLACEABLE)
private static Block _waterBlock;              // Blocks.water
private static Block _solidBlock;              // Blocks.dirt
private static Block _airBlock;                // Blocks.air
private static Block _replaceableBlock;        // Blocks.air
```

**init() method structure:**
```java
public static void init() {
  if (initialized) return;
  initialized = true;

  // Template blocks
  soulsandId = Block.getIdFromBlock(Blocks.soul_sand);
  substituteBlockStateId = Block.getIdFromBlock(Blocks.dirt) << 4;
  _waterBlock = Blocks.water;
  _solidBlock = Blocks.dirt;
  _airBlock = Blocks.air;
  _replaceableBlock = Blocks.air;

  // Interactables — populated from InteractableBlocks.NAMES (see task 1.8)
  for (String name : InteractableBlocks.NAMES) {
    Block b = Block.getBlockFromName(name);
    if (b != null) interactableBlocks.add(Block.getIdFromBlock(b));
  }

  // Chests are always interactable
  interactableBlocks.add(Block.getIdFromBlock(Blocks.chest));
  interactableBlocks.add(Block.getIdFromBlock(Blocks.ender_chest));
  interactableBlocks.add(Block.getIdFromBlock(Blocks.trapped_chest));

  // blocksCantBreak — unbreakable blocks (hardness < 0)
  for (int id : UNBREAKABLE_BLOCK_IDS) blocksCantBreak.add(id);

  // blocksToAvoid
  blocksToAvoid.add(Block.getIdFromBlock(Blocks.fire));
  blocksToAvoid.add(Block.getIdFromBlock(Blocks.web));
  blocksToAvoid.add(Block.getIdFromBlock(Blocks.lava));

  // Liquids
  liquids.add(Block.getIdFromBlock(Blocks.water));
  liquids.add(Block.getIdFromBlock(Blocks.lava));
  waters.add(Block.getIdFromBlock(Blocks.water));

  // Replaceables
  replaceables.add(Block.getIdFromBlock(Blocks.air));
  replaceables.add(Block.getIdFromBlock(Blocks.water));
  replaceables.add(Block.getIdFromBlock(Blocks.lava));
  replaceables.add(Block.getIdFromBlock(Blocks.tallgrass));
  replaceables.add(Block.getIdFromBlock(Blocks.deadbush));
  replaceables.add(Block.getIdFromBlock(Blocks.snow_layer));
  replaceables.add(Block.getIdFromBlock(Blocks.vine));
  replaceables.add(Block.getIdFromBlock(Blocks.red_flower));
  replaceables.add(Block.getIdFromBlock(Blocks.yellow_flower));
  replaceables.add(Block.getIdFromBlock(Blocks.brown_mushroom));
  replaceables.add(Block.getIdFromBlock(Blocks.red_mushroom));
  replaceables.add(Block.getIdFromBlock(Blocks.double_plant));
  replaceables.add(Block.getIdFromBlock(Blocks.waterlily));

  // Climbables
  climbables.add(Block.getIdFromBlock(Blocks.ladder));
  // vine is commented out in TS, so we leave it out too

  // Gravity blocks
  gravityBlocks.add(Block.getIdFromBlock(Blocks.sand));
  gravityBlocks.add(Block.getIdFromBlock(Blocks.gravel));

  // Openable — non-iron fence gates
  openable.add(Block.getIdFromBlock(Blocks.fence_gate));
  openable.add(Block.getIdFromBlock(Blocks.acacia_fence_gate));
  openable.add(Block.getIdFromBlock(Blocks.birch_fence_gate));
  openable.add(Block.getIdFromBlock(Blocks.dark_oak_fence_gate));
  openable.add(Block.getIdFromBlock(Blocks.jungle_fence_gate));
  openable.add(Block.getIdFromBlock(Blocks.oak_fence_gate));
  openable.add(Block.getIdFromBlock(Blocks.spruce_fence_gate));

  // Scaffolding block items (block IDs as items, for placement)
  scaffoldingBlockItems.add(Block.getIdFromBlock(Blocks.dirt));
  scaffoldingBlockItems.add(Block.getIdFromBlock(Blocks.cobblestone));

  // mlgItems = empty
}
```

**Test strategy:** JUnit (pure). Create a `BlockInfoTest` that:
1. Calls `BlockInfo.init()` once (use @BeforeClass).
2. Asserts membership in each set for known 1.8.9 block IDs (e.g., climbables.contains(ladderId), liquids.contains(waterId), replaceables.contains(airId), gravityBlocks.contains(sandId), etc.).
3. Asserts non-membership for blocks that shouldn't be in each set.
4. Asserts `soulsandId == Block.getIdFromBlock(Blocks.soul_sand)`.
5. Asserts `substituteBlockStateId` is dirt's block ID << 4.

Note: JUnit for static set population works because we can reference `Block.getIdFromBlock()` and `Blocks.*` in an off-game context. The test calls `init()` (which only uses static `Blocks.*` constants — no world needed) and checks set membership.

**Steps:**
1. [ ] Create `BlockInfo.java` with all static field declarations and the `init()` method as specified above.
2. [ ] Create `src/test/java/com/dino/world/BlockInfoTest.java`.
3. [ ] Write failing JUnit tests: assert set membership for known block types.
4. [ ] Run test (`./gradlew test --tests "com.dino.world.BlockInfoTest"`) — fails because init() body is empty.
5. [ ] Implement `init()` with hardcoded set population.
6. [ ] Run tests — pass.
7. [ ] Commit `feat(p1): BlockInfo static sets + init`.

---

## TASK 1.4 — BlockInfo.fromBlock derivation

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\cacheWorld.ts` (BlockInfo.fromBlock, lines 215–330).

**Contract:**
```java
public static BlockInfo fromBlock(Object b);
```

**Goal:** Translate a MC 1.8.9 `IBlockState` (or `Block`) into pathfinding semantics. The `Object b` parameter is the generic bridge; internally, the method inspects the object's runtime type:
- If `b` is `IBlockState`: extract block + metadata from the state.
- If `b` is `Block` (synthetic): treat it as a simple full block or air.

**Core logic adaptation (TS → 1.8.9):**

```
TS branch: b.boundingBox === 'block'
Java equivalent: block.isFullBlock() || block.isOpaqueCube() || block.getCollisionBoundingBox(state, world, pos) != null

TS height: max of shape[4] + b.position.y
1.8.9 height: get max Y from getCollisionBoundingBox() (or y+1 for full blocks)

TS physical: true for boundingBox==='block'
1.8.9 physical: true if getCollisionBoundingBox() != null AND NOT instanceof BlockCarpet

TS walkthrough: climbable || carpets.has(b.type)
1.8.9 walkthrough: climbable || block instanceof BlockCarpet

TS liquid: liquids.has(b.type) || waterlogged
1.8.9 liquid: liquids.has(type) — waterlogged is always false
```

**fromBlock(IBlockState state, BlockPos pos) — internal helper (new, not in master contract):**
```java
// Internal implementation — BridgeCacheSyncWorld calls this.
// Falls back to the Object-based signature for synthetic blocks.
public static BlockInfo fromBlock(IBlockState state, BlockPos pos, WorldClient world) {
  Block block = state.getBlock();
  int type = Block.getIdFromBlock(block);
  Vec3d position = new Vec3d(pos.getX(), pos.getY(), pos.getZ());

  // Determine collision box
  AxisAlignedBB collisionBox = block.getCollisionBoundingBox(world, pos, state);
  boolean hasCollision = collisionBox != null;
  boolean isFullBlock = block.isFullBlock();    // full cube
  boolean isOpaqueCube = block.isOpaqueCube();
  boolean isCarpet = block instanceof BlockCarpet;
  boolean isFence = block instanceof BlockFence;

  double height;
  if (isFullBlock || (isOpaqueCube && hasCollision)) {
    height = pos.getY() + 1.0;                      // full block
  } else if (hasCollision) {
    height = collisionBox.maxY;                      // max of collision box
  } else {
    height = pos.getY();                             // air-like
  }

  boolean physical = hasCollision && !isCarpet;      // physical blocks you bump into
  boolean climbableRow = climbables.contains(type);
  boolean safe = !blocksToAvoid.contains(type);
  boolean walkthrough = (climbableRow || isCarpet || !hasCollision) && safe;

  if (hasCollision || isFullBlock || isOpaqueCube) {
    // "boundingBox === 'block'" branch
    return new BlockInfo(
      replaceables.contains(type) && !physical,
      gravityBlocks.contains(type),
      walkthrough,
      safe,
      physical,
      false,                       // liquid = false
      climbableRow,
      height,
      openable.contains(type),
      position,
      type,
      null                         // block ref — no prismarine Block to carry
    );
  } else {
    // "else" branch — non-physical / empty
    return new BlockInfo(
      replaceables.contains(type),
      false,                       // canFall = false
      true,                        // walkthrough = true
      true,                        // safe = true
      false,                       // physical = false
      liquids.contains(type) || false,  // waterlogged always false
      false,                       // climbable = false
      height,                      // pos.getY()
      false,                       // openable = false
      position,
      type,
      null
    );
  }
}
```

**fromBlock(Object b) — public API (exact contract):**
```java
public static BlockInfo fromBlock(Object b) {
  if (b == null) return INVALID;
  // For synthetic calls (SOLID/AIR/WATER/REPLACEABLE) where `b` is a Block:
  if (b instanceof Block) {
    Block block = (Block) b;
    int type = Block.getIdFromBlock(block);
    // Map known template blocks
    // (These handle the case where SOLID/AIR/WATER/REPLACEABLE pass a Block reference.
    //  The real runtime path goes through the IBlockState overload.)
    // ... returns appropriately constructed BlockInfo.
  }
  throw new IllegalArgumentException("fromBlock expects IBlockState or Block");
}
```

**INVALID constant:**
```java
public static final BlockInfo INVALID = new BlockInfo(false, false, false, false,
  false, false, false, 0, false, new Vec3d(0, 0, 0), -1);
```

**Static factory helpers:**
```java
public static BlockInfo SOLID(Vec3d p) {
  return new BlockInfo(false, false, false, true, true, false, false,
    p.y + 1, false, p, Block.getIdFromBlock(Blocks.dirt));
}
public static BlockInfo AIR(Vec3d p) {
  return new BlockInfo(true, false, true, true, false, false, false,
    p.y, false, p, Block.getIdFromBlock(Blocks.air));
}
public static BlockInfo WATER(Vec3d p) {
  return new BlockInfo(false, false, false, false, true, true, false,
    p.y + 1, false, p, Block.getIdFromBlock(Blocks.water));
}
public static BlockInfo REPLACEABLE(Vec3d p) {
  return new BlockInfo(true, false, true, true, false, false, false,
    p.y, false, p, Block.getIdFromBlock(Blocks.air));
}
```

**1.8.9 adaptation details:**
- `AxisAlignedBB` is from `net.minecraft.util.AxisAlignedBB` — immutable. `collisionBox.maxY` accesses the public final field.
- `block.getCollisionBoundingBox(world, pos, state)` returns null for air, water, grass, etc.
- `BlockCarpet` is `net.minecraft.block.BlockCarpet` — exists in 1.8.9.
- `BlockFence` is `net.minecraft.block.BlockFence` — exists in 1.8.9.
- `isFullBlock()` returns true for blocks with full 16x16x16 cube shape.
- `isOpaqueCube()` returns true for blocks that are fully opaque (light doesn't pass).

**Test strategy:** JUnit (pure, with mocked state). The `fromBlock` derivation is pure logic given a block type and collision box state. Test:
1. `fromBlock(Blocks.stone)` → physical=true, walkthrough=false, height=pos.y+1, solidFull=true.
2. `fromBlock(Blocks.air)` → physical=false, walkthrough=true, replaceable=true, liquid=false.
3. `fromBlock(Blocks.water)` → physical=false, walkthrough=true, liquid=true, replaceable=true.
4. `fromBlock(Blocks.ladder)` → physical=true, walkthrough=true, climbable=true.
5. `fromBlock(Blocks.web)` → physical=true, walkthrough=false, safe=false (in blocksToAvoid).
6. `fromBlock(Blocks.sand)` → physical=true, canFall=true.
7. `fromBlock(Blocks.carpet)` → physical=false, walkthrough=true, height=pos.y+0.0625.
8. `fromBlock(Blocks.fence)` → physical=true, walkthrough=false (not climbable, not carpet).

Note: These tests call `fromBlock(Object b)` where `b` is an `IBlockState` obtained from `block.getDefaultState()`. The tests run in a JUnit context where the `Blocks.*` constants are available from the Minecraft jar (which is a compile dependency via Forge gradle). No world is needed for `getDefaultState()`.

**Steps:**
1. [ ] Add `fromBlock(Object b)`, the internal `fromBlock(IBlockState, BlockPos, WorldClient)` helper, `INVALID`, `SOLID`, `AIR`, `WATER`, `REPLACEABLE`, and the `isInvalid()` / `dY()` / `solidFull` computed fields to `BlockInfo.java`.
2. [ ] Write JUnit tests for each case above.
3. [ ] Run tests — fail (no derivation logic yet).
4. [ ] Implement derivation logic.
5. [ ] Run tests — pass.
6. [ ] Commit `feat(p1): BlockInfo.fromBlock derivation`.

---

## TASK 1.5 — BlockInfo.getBBs / loadAdditionalInfo

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\cacheWorld.ts` (lines 365–404).

**Files to modify:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\BlockInfo.java`

**getBBs()**: Returns the AABB collision boxes for the block.

TS code:
```js
public getBBs(): AABB[] {
  if (this.block != null) {
    return this.block.shapes.map((shape) => AABB.fromShape(shape, this.position))
  } else {
    const hW = 0.5
    return [new AABB(this.position.x - hW, this.position.y, this.position.z - hW,
                     this.position.x + hW, this.height, this.position.z + hW)]
  }
}
```

1.8.9 adaptation (`(new, not in master contract)` helper) — uses `addCollisionBoxesToList` so fences, stairs, slabs, and all multi-box blocks return every collision box. The P2 physics collision sweep consumes `getBBs()` and must see the full set of boxes or collision drift results:
```java
public AABB[] getBBs(WorldClient world, BlockPos pos) {
  IBlockState state = world.getBlockState(pos);
  Block block = state.getBlock();

  // Fast path: full cube blocks (stone, dirt, etc.) have exactly one box
  if (block.isFullBlock()) {
    AxisAlignedBB box = block.getCollisionBoundingBox(world, pos, state);
    if (box != null) {
      return new AABB[] { AABB.fromMc(box) };
    }
  }

  // General path: collect every collision box via addCollisionBoxesToList.
  // 1.8.9 signature:
  //   addCollisionBoxesToList(World, BlockPos, IBlockState,
  //                           AxisAlignedBB (full-block mask),
  //                           List<AxisAlignedBB>,
  //                           Entity (can be null))
  List<AxisAlignedBB> boxes = new java.util.ArrayList<>();
  AxisAlignedBB fullMask = new AxisAlignedBB(pos, pos.add(1, 1, 1));
  block.addCollisionBoxesToList(world, pos, state, fullMask, boxes, null);

  if (!boxes.isEmpty()) {
    AABB[] result = new AABB[boxes.size()];
    for (int i = 0; i < boxes.size(); i++) {
      result[i] = AABB.fromMc(boxes.get(i));
    }
    return result;
  }

  // No collision box — return the synthetic box from height/position
  double hw = 0.5;
  return new AABB[] {
    new AABB(this.position.x - hw, this.position.y, this.position.z - hw,
             this.position.x + hw, this.height, this.position.z + hw)
  };
}
```

`AABB.fromMc(AxisAlignedBB)` — add to the P0 `com.dino.util.AABB` class:
```java
public static AABB fromMc(AxisAlignedBB mc) {
  return new AABB(mc.minX, mc.minY, mc.minZ, mc.maxX, mc.maxY, mc.maxZ);
}
```

**loadAdditionalInfo**: Queries adjacent blocks for liquid (dontCreateFlow) and falling-block (dontMineUnderFallingBlock) checks.

TS code:
```js
public loadAdditionalInfo(movement: Movement): void {
  if (this.additionalLoaded) return;
  this.additionalLoaded = true;
  if (movement.settings.dontCreateFlow || movement.settings.dontMineUnderFallingBlock) {
    const top = movement.getBlockInfo(this.position, 0, 1, 0);
    if (movement.settings.dontCreateFlow) {
      if (top.liquid) this._waterAround = true;
      else if (movement.getBlockInfo(this.position, -1, 0, 0).liquid) this._waterAround = true;
      else if (movement.getBlockInfo(this.position, 1, 0, 0).liquid) this._waterAround = true;
      else if (movement.getBlockInfo(this.position, 0, 0, -1).liquid) this._waterAround = true;
      else if (movement.getBlockInfo(this.position, 0, 0, 1).liquid) this._waterAround = true;
    }
    if (movement.settings.dontMineUnderFallingBlock) {
      if (top.canFall) this._fallBlockOver = true;
    }
  }
}
```

1.8.9 adaptation:
```java
public void loadAdditionalInfo(Movement movement) {
  if (additionalLoaded) return;
  additionalLoaded = true;
  // In 1.8.9, Movement doesn't exist yet at P1 time.
  // For now, provide an overload that takes settings directly:
}

// Used by Movement when it queries BlockInfo during neighbor generation.
public void loadAdditionalInfo(MovementSettings settings, World world, BlockPos pos) {
  if (additionalLoaded) return;
  additionalLoaded = true;
  if (settings.dontCreateFlow || settings.dontMineUnderFallingBlock) {
    BlockInfo top = world.getBlockInfo(new Vec3d(pos.getX(), pos.getY() + 1, pos.getZ()));
    if (settings.dontCreateFlow) {
      if (top.liquid) { _waterAround = true; }
      else if (world.getBlockInfo(new Vec3d(pos.getX() - 1, pos.getY(), pos.getZ())).liquid) { _waterAround = true; }
      else if (world.getBlockInfo(new Vec3d(pos.getX() + 1, pos.getY(), pos.getZ())).liquid) { _waterAround = true; }
      else if (world.getBlockInfo(new Vec3d(pos.getX(), pos.getY(), pos.getZ() - 1)).liquid) { _waterAround = true; }
      else if (world.getBlockInfo(new Vec3d(pos.getX(), pos.getY(), pos.getZ() + 1)).liquid) { _waterAround = true; }
    }
    if (settings.dontMineUnderFallingBlock) {
      if (top.canFall) _fallBlockOver = true;
    }
  }
}
```

**Test strategy:** JUnit (pure logic) for `getBBs` — given known block properties (height, position), assert AABB bounds. IN-GAME VERIFICATION for `loadAdditionalInfo` — place a water block next to stone, check `waterAround()` returns true for the stone.

**Steps:**
1. [ ] Add `getBBs(WorldClient, BlockPos)` and `loadAdditionalInfo` to `BlockInfo.java`.
2. [ ] Add `waterAround()` / `fallBlockOver()` accessors and `_waterAround` / `_fallBlockOver` fields.
3. [ ] Add `dY` computed field (`height - position.y`).
4. [ ] JUnit: test `getBBs` for full block (stone) produces correct AABB.
5. [ ] JUnit: test `getBBs` for air block produces correct AABB.
6. [ ] IN-GAME VERIFICATION: place water next to a stone block, verify `loadAdditionalInfo` sets `waterAround=true`.
7. [ ] Commit `feat(p1): BlockInfo.getBBs + loadAdditionalInfo`.

---

## TASK 1.6 — CacheSyncWorld (LRU + getBlock / getBlockInfo / getBlockStateId)

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\cacheWorld.ts` (CacheSyncWorld class, lines 442–574).

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\CacheSyncWorld.java`

**Goal:** Implements the `World` interface with an LRU cache over `Minecraft.getMinecraft().theWorld`.

**Cache design:**
- LRU cache with 100,000 entry max and 10-second TTL.
- Use Guava's `CacheBuilder` (shipped with MC 1.8.9 Forge):
  ```java
  private final Cache<String, BlockInfo> blockInfoCache = CacheBuilder.newBuilder()
    .maximumSize(100000)
    .expireAfterAccess(10, TimeUnit.SECONDS)
    .<String, BlockInfo>build();
  ```
- Cache key: `"x:y:z"` string (from `pos.getX() + ":" + pos.getY() + ":" + pos.getZ()`).
- No separate block cache; BlockInfo contains a reference to the block state/type.

**Constructor:**
```java
public CacheSyncWorld(BotProxy bot) {
  this.bot = bot;
  // Subscribe to block update events for cache invalidation (via CustomBlockEvents, task 1.9)
}
```

**getBlock (Object return — IBlockState):**
```java
public Object getBlock(Vec3d pos) {
  BlockPos bp = new BlockPos(Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z));
  String key = keyOf(bp);
  BlockInfo cached = blockInfoCache.getIfPresent(key);
  if (cached != null) {
    // Return the block from cached info (need to store IBlockState reference)
    // In 1.8.9, the "block" is actually an IBlockState
    // For cached entries, we reconstruct from the world:
    return mc.theWorld.getBlockState(bp);
  }
  IBlockState state = mc.theWorld.getBlockState(bp);
  if (state != null) {
    BlockInfo info = BlockInfo.fromBlock(state, bp, mc.theWorld);
    blockInfoCache.put(key, info);
  }
  return state;
}
```

**getBlockInfo:**
```java
public BlockInfo getBlockInfo(Vec3d pos) {
  BlockPos bp = new BlockPos(Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z));
  String key = keyOf(bp);

  BlockInfo cached = blockInfoCache.getIfPresent(key);
  if (cached != null) return cached;

  IBlockState state = mc.theWorld.getBlockState(bp);
  if (state == null || state.getBlock() == Blocks.air) {
    // Return AIR for null state / unloaded chunks
    BlockInfo air = BlockInfo.AIR(new Vec3d(pos.x, pos.y, pos.z));
    blockInfoCache.put(key, air);
    return air;
  }
  BlockInfo info = BlockInfo.fromBlock(state, bp, mc.theWorld);
  blockInfoCache.put(key, info);
  return info;
}
```

**getBlockStateId:**
```java
public Integer getBlockStateId(Vec3d pos) {
  BlockPos bp = new BlockPos(Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z));
  IBlockState state = mc.theWorld.getBlockState(bp);
  if (state == null) return null;
  return Block.getIdFromBlock(state.getBlock()) << 4 | state.getBlock().getMetaFromState(state);
}
```

**minY:**
```java
public int minY() {
  // In 1.8.9 the overworld has min Y = 0; the Nether also 0.
  // For dimensions, check WorldProvider: mc.theWorld.provider.getActualHeight()
  return 0;
}
```

**raycast:**
```java
public RayType raycast(Vec3d from, Vec3d dir, double range,
                       java.util.function.Predicate<Object> matcher) {
  // Delegates to mc.theWorld.rayTraceBlocks (task 1.7)
  // For now return null (will be implemented in task 1.7)
  return null;
}
```

**cleanup:**
```java
public void cleanup() {
  blockInfoCache.cleanUp();    // Guava Cache.cleanUp()
}
```

**1.8.9 adaptations:**
- `pos.floored()` → `new BlockPos(Math.floor(x), Math.floor(y), Math.floor(z))`.
- `world.getBlock(pos)` → `mc.theWorld.getBlockState(bp).getBlock()` or `mc.theWorld.getBlockState(bp)`.
- No `world.getBlockStateId(pos)` → compute from block+meta.
- Block update listener: require `CustomBlockEvents` (task 1.9). For now, cache invalidation on update is a no-op.
- `mc.theWorld` may be null (not yet loaded). `getBlock`/`getBlockInfo` must null-check.

**Test strategy:** IN-GAME VERIFICATION. Place known blocks, query `getBlockInfo`, assert the returned `BlockInfo` has correct properties (physical, walkthrough, etc.). Verify cache hit by subsequent calls returning same object reference (or equal). Verify `getBlockStateId` returns consistent value.

**Steps:**
1. [ ] Create `CacheSyncWorld.java` implementing `World`.
2. [ ] Implement Guava Cache LRU with 100k/10s settings.
3. [ ] Implement `getBlock`, `getBlockInfo`, `getBlockStateId`, `minY`, `cleanup` as above.
4. [ ] IN-GAME VERIFICATION: place stone, query `getBlockInfo`, verify physical=true; place air, verify physical=false.
5. [ ] IN-GAME VERIFICATION: call `getBlockInfo` twice for same pos, verify second call returns cache hit (no crash, correct values).
6. [ ] IN-GAME VERIFICATION: verify `getBlockStateId` returns consistent value.
7. [ ] Commit `feat(p1): CacheSyncWorld with Guava LRU cache`.

---

## TASK 1.7 — Raycast → world.rayTraceBlocks

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\worldInterface.ts` (raycast signature), `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\cacheWorld.ts` (line 490–492 — `CacheSyncWorld.raycast` delegates to `bot.world.raycast`).

**Files to modify:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\CacheSyncWorld.java`
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\World.java` (if raycast default needed)

**Goal:** Implement the `raycast` method on `CacheSyncWorld` using `WorldClient.rayTraceBlocks`.

**1.8.9 API:**
```java
MovingObjectPosition rayTraceBlocks(Vec3 start, Vec3 end, boolean stopOnLiquid,
                                     boolean ignoreCollision, boolean returnLastUncollidable);
```
Or the simpler:
```java
MovingObjectPosition rayTraceBlocks(Vec3 start, Vec3 end);
```

**Implementation:**
```java
public RayType raycast(Vec3d from, Vec3d dir, double range,
                       java.util.function.Predicate<Object> matcher) {
  WorldClient world = Minecraft.getMinecraft().theWorld;
  if (world == null) return null;

  Vec3 start = from.toMc();
  Vec3 end = from.plus(dir.scaled(range)).toMc();

  // Primary ray trace through the world
  MovingObjectPosition mop = world.rayTraceBlocks(start, end, false, false, false);

  if (mop == null || mop.typeOfHit == MovingObjectPosition.MovingObjectType.MISS) {
    return null;
  }

  // If a matcher is provided, verify the hit block passes the matcher
  if (matcher != null) {
    IBlockState hitState = world.getBlockState(mop.getBlockPos());
    if (!matcher.test(hitState)) {
      return null;  // Matcher rejected the block
    }
  }

  // Build RayType
  Vec3d hitVec = Vec3d.fromMc(mop.hitVec);
  EnumFacing face = mop.sideHit;
  BlockPos hitPos = mop.getBlockPos();
  IBlockState hitState = world.getBlockState(hitPos);

  // Build iteration data if available
  List<RayTypeIteration> iterations = null;
  // (RayTraceBlocks doesn't produce iteration breadcrumbs; leave null)

  return new RayType(hitVec, face, iterations, hitState, hitPos);
}
```

**1.8.9 adaptations:**
- `MovingObjectPosition.typeOfHit` compared against enum `MovingObjectPosition.MovingObjectType.BLOCK` / `MISS` / `ENTITY`.
- `mop.getBlockPos()` returns the `BlockPos` of the hit block.
- `mop.sideHit` returns `EnumFacing` directly.
- `mop.hitVec` returns `Vec3` (MC's immutable version) — convert to our `Vec3d`.
- The TS `matcher` parameter filters blocks during ray traversal. 1.8.9's `rayTraceBlocks` does not support per-step filtering, so we apply the matcher as a post-check. This is a documented fidelity difference: the Java version rejects the entire trace if the hit block doesn't match, while the TS version skips non-matching blocks and continues. An advanced implementation that does step-by-step tracing can be added later if needed.

**Advanced matcher support (optional refinement, not required for DoD):**
Walk along the ray in small steps, query `world.getBlockState(pos)` at each integer coordinate, apply matcher, and return the first match. This matches the TS behavior at higher cost.
```java
// Fallback when matcher rejects the first hit: step through
if (matcher != null && !matcher.test(hitState)) {
  Vec3d step = dir.scaled(0.1);  // step size
  for (double d = 0; d < range; d += 0.1) {
    Vec3d p = from.plus(dir.scaled(d));
    BlockPos bp = new BlockPos(p.x, p.y, p.z);
    IBlockState state = world.getBlockState(bp);
    if (state.getBlock() != Blocks.air && matcher.test(state)) {
      // Found matching block
      Vec3d intersection = p;  // approximate
      return new RayType(intersection, null, null, state, bp);
    }
  }
  return null;
}
```

**Test strategy:** IN-GAME VERIFICATION.
1. Place a stone block at (0, 4, 0). Stand at (0, 4, 5) facing north (-Z). Call `raycast(from=(0,4,5, dir=(0,0,-1), range=10, matcher=null)`. Expected: `intersect` z ≈ 4.5, `blockPos` = (0, 4, 0), `face` = NORTH (positive Z face hit from the south side... actually NORTH faces negative Z. Let me think: standing at z=5 looking at z=0, the face hit is NORTH (facing negative Z). So `face = EnumFacing.NORTH`).
2. Place a glass block. Verify `raycast` still hits it (glass returns a collision box in 1.8.9).
3. Place air at position. Verify `raycast` returns null (no block hit within range).
4. Place water at (0, 4, 0), stand at (0, 4, 5). Verify `raycast` returns null or hit depends on `stopOnLiquid` flag (we use false = stop on liquid, so it should hit water).

**Steps:**
1. [ ] Implement `raycast` in `CacheSyncWorld.java` using `world.rayTraceBlocks`.
2. [ ] Handle matcher (post-check or step-through).
3. [ ] IN-GAME VERIFICATION: place blocks and verify raycast hits.
4. [ ] IN-GAME VERIFICATION: verify raycast returns null for empty space.
5. [ ] Commit `feat(p1): CacheSyncWorld raycast via world.rayTraceBlocks`.

---

## TASK 1.8 — InteractableBlocks (pruned for 1.8.9)

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\interactable.ts` (135 entries).

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\InteractableBlocks.java`

**Goal:** A Java constant array/list of 1.8.9 block registry names (Strings), pruned from the TS source.

**Removal rules (from spec §5.6):**
1. Remove all `*_shulker_box` entries (1.13+).
2. Remove `barrel`, `campfire`, `composter`, `smoker`, `blast_furnace`, `smithing_table`, `fletching_table`, `bell`, `stonecutter`, `scaffolding` (1.14+).
3. Remove `saddle` (item, not a block).
4. Remove entity entries: `armor_stand`, `end_crystal`, `item_frame`, `*_minecart`, `*_boat` (these are entities, not blocks in 1.8.9).
5. Rename `trap_door` → `trapdoor` (1.8.9 registry name).
6. Rename `wood_button` → `wooden_button` (1.8.9 registry name).
7. Rename `command` → `command_block` (1.8.9 registry name; keep `repeating_command_block` which was added in 1.9+, but check — actually `repeating_command_block` and `chain_command_block` don't exist in 1.8.9. Only `command_block` exists).
8. Rename `bed_block` → `bed` (1.8.9 registry name).
9. Remove `diode`, `diode_block_off`, `diode_block_on` — these are old prismarine names for repeaters. In 1.8.9, the registry names are `unpowered_repeater` and `powered_repeater` (both already in the list).
10. Remove `repeating_command_block` (1.9+), `command_block_minecart` (entity).
11. Remove `daylight_detector_inverted` (1.9+ name; in 1.8.9 it's just `daylight_detector` — but both are listed; keep only `daylight_detector`).
12. Remove `redstone_comparator_off` / `redstone_comparator_on` (1.9+ names; in 1.8.9 it's `unpowered_comparator` / `powered_comparator` — keep `comparator` and the `redstone_comparator_*` variants... actually in 1.8.9 the comparator is registered as `minecraft:comparator` with metadata for powered/unpowered. The TS names `redstone_comparator_off`, `redstone_comparator_on` are prismarine names for the two variants. In 1.8.9 Forge, looking at `Blocks.unpowered_comparator` and `Blocks.powered_comparator` — these ARE the block references. But registry names... actually in 1.8.9, `GameData.getBlockRegistry().getNameForObject(Blocks.unpowered_comparator)` returns `minecraft:unpowered_comparator`. So we should use `unpowered_comparator` and `powered_comparator`. However the list already has `comparator`, so we keep that. Remove the `redstone_comparator_*` variants and add `unpowered_comparator` / `powered_comparator`.)

Wait, I'm over-thinking the exact registry names. The key point is: in `BlockInfo.init()`, we do `Block.getBlockFromName(name)` to resolve the name to a `Block` object, then add its ID to `interactableBlocks`. If the name doesn't match the 1.8.9 registry, `getBlockFromName` returns null and the entry is silently skipped. So we should use the EXACT 1.8.9 registry names.

1.8.9 registry names (via `Block.blockRegistry.getNameForObject(block)`):
- `minecraft:acacia_door`, `minecraft:acacia_fence_gate`, `minecraft:acacia_button` (but acacia button doesn't exist in 1.8.9 — only stone_button and wooden_button exist; all wood-type buttons are the same block with different metadata)
- Actually in 1.8.9, there's only one `minecraft:wooden_button` block (metadata distinguishes oak, spruce, birch, jungle, acacia, dark_oak). Similarly for doors, trapdoors, fence gates, etc. So the list should reference the base block names.

Let me reconsider. The TS list has separate entries for each wood variant because prismarine-block v2 splits them into separate block types. In 1.8.9, the physical block is the same (e.g., `minecraft:wooden_button`), and the wood type is in metadata.

So the pruned 1.8.9 list should use the 1.8.9 registry names:

```java
public static final String[] NAMES = {
  // Doors — 1.8.9 uses separate blocks for iron vs. wood, but all wood doors share
  // "minecraft:wooden_door". The individual acacia/birch/etc. door names don't exist
  // as separate blocks in 1.8.9 (they're the same block with metadata).
  // BUT: the interactable check is about whether the block is "right-clickable".
  // In 1.8.9, right-clicking ANY wooden door opens it — they're all Blocks.wooden_door.
  // Similarly, fence gates: one block (Blocks.fence_gate) with metadata.
  
  // Actual 1.8.9 block registry names for interactable blocks:
  "wooden_door",
  "iron_door",
  "fence_gate",          // all wood types share this one block
  "trapdoor",            // renamed from trap_door; all wood types share
  "iron_trapdoor",       // 1.8.9 has this
  "wooden_button",       // renamed from wood_button
  "stone_button",
  "anvil",
  "beacon",
  "bed",                 // renamed from bed_block
  "brewing_stand",
  "cauldron",
  "chest",
  "ender_chest",
  "trapped_chest",
  "command_block",       // renamed from command; also replaces command_block entry
  "comparator",           // unpowered_comparator+powered_comparator share this name in 1.8.9? No — they're separate
  "unpowered_comparator",
  "powered_comparator",
  "crafting_table",
  "daylight_detector",
  "dispenser",
  "dropper",
  "enchanting_table",
  "end_portal_frame",    // ender_portal_frame → end_portal_frame
  "farmland",
  "flower_pot",
  "furnace",
  "lit_furnace",
  "hopper",
  "jukebox",
  "lever",
  "note_block",
  "powered_repeater",
  "unpowered_repeater",
  "redstone_torch",
  "redstone_ore",        // also lit_redstone_ore
  "lit_redstone_ore",
  "sign",                // standing_sign
  "standing_sign",
  "wall_sign",
  "tnt",
  "dragon_egg",
  "enchantment_table",   // alternate name, matches TS list
};
```

Wait, I need to be more careful. Let me look at what `Block.getBlockFromName(String name)` accepts. In 1.8.9 Forge, `Block.getBlockFromName` looks up by the registry name (either `"minecraft:xxx"` or `"xxx"`).

For 1.8.9's registry, key interactable blocks:

| Registry name | Block constant | Notes |
|---|---|---|
| `wooden_door` | `Blocks.wooden_door` | |
| `iron_door` | `Blocks.iron_door` | |
| `fence_gate` | `Blocks.fence_gate` | Only one fence gate in 1.8.9 |
| `trapdoor` | `Blocks.trapdoor` | |
| `iron_trapdoor` | `Blocks.iron_trapdoor` | |
| `wooden_button` | `Blocks.wooden_button` | |
| `stone_button` | `Blocks.stone_button` | |
| `anvil` | `Blocks.anvil` | |
| `beacon` | `Blocks.beacon` | |
| `bed` | `Blocks.bed` | |
| `brewing_stand` | `Blocks.brewing_stand` | |
| `cauldron` | `Blocks.cauldron` | |
| `chest` | `Blocks.chest` | |
| `ender_chest` | `Blocks.ender_chest` | |
| `trapped_chest` | `Blocks.trapped_chest` | |
| `command_block` | `Blocks.command_block` | |
| `unpowered_comparator` | `Blocks.unpowered_comparator` | |
| `powered_comparator` | `Blocks.powered_comparator` | |
| `crafting_table` | `Blocks.crafting_table` | |
| `daylight_detector` | `Blocks.daylight_detector` | |
| `dispenser` | `Blocks.dispenser` | |
| `dropper` | `Blocks.dropper` | |
| `enchanting_table` | `Blocks.enchanting_table` | |
| `end_portal_frame` | `Blocks.end_portal_frame` | |
| `farmland` | `Blocks.farmland` | |
| `flower_pot` | `Blocks.flower_pot` | |
| `furnace` | `Blocks.furnace` | |
| `lit_furnace` | `Blocks.lit_furnace` | |
| `hopper` | `Blocks.hopper` | |
| `jukebox` | `Blocks.jukebox` | |
| `lever` | `Blocks.lever` | |
| `note_block` | `Blocks.noteblock` | Note: registry name is `noteblock` |
| `powered_repeater` | `Blocks.powered_repeater` | |
| `unpowered_repeater` | `Blocks.unpowered_repeater` | |
| `redstone_torch` | `Blocks.redstone_torch` | |
| `lit_redstone_torch` | `Blocks.lit_redstone_torch` | |
| `redstone_ore` | `Blocks.redstone_ore` | |
| `lit_redstone_ore` | `Blocks.lit_redstone_ore` | |
| `standing_sign` | `Blocks.standing_sign` | |
| `wall_sign` | `Blocks.wall_sign` | |
| `tnt` | `Blocks.tnt` | |
| `dragon_egg` | `Blocks.dragon_egg` | |
| `skull` | `Blocks.skull` | Not in TS list but interactable in 1.8.9 |

**Pruned from original** (removed: `*_shulker_box`, `campfire`, `barrel`, `composter`, `smoker`, `blast_furnace`, `smithing_table`, `fletching_table`, `bell`, `stonecutter`, `saddle`, `armor_stand`, `end_crystal`, `item_frame`, `*_minecart`, `*_boat`, `command_block_minecart`, `repeating_command_block`, `daylight_detector_inverted`, `redstone_comparator_off`, `redstone_comparator_on`). Renamed: `trap_door` → `trapdoor`, `wood_button` → `wooden_button`, `command` → `command_block`, `bed_block` → `bed`, `note_block` → `noteblock`. Each name is a 1.8.9 registry name that `Block.getBlockFromName()` can resolve; if a name does not exist in 1.8.9, `init()` skips it silently (null-safe loop). The array includes only blocks that are right-click-interactable in 1.8.9.

**Final InteractableBlocks.NAMES (1.8.9):**

```java
public static final String[] NAMES = {
  // ===== DOORS (1.8.9: wooden_door is the only door block, iron_door is separate) =====
  "wooden_door",
  "iron_door",

  // ===== FENCE GATES (1.8.9: only Blocks.fence_gate, all wood types are metadata) =====
  "fence_gate",

  // ===== TRAPDOORS =====
  "trapdoor",
  "iron_trapdoor",

  // ===== BUTTONS =====
  "wooden_button",
  "stone_button",

  // ===== ANVILS =====
  "anvil",
  // chipped_anvil and damaged_anvil are metadata states, not separate blocks

  // ===== UTILITY =====
  "beacon",
  "bed",
  "brewing_stand",
  "cauldron",

  // ===== CONTAINERS =====
  "chest",
  "ender_chest",
  "trapped_chest",
  "dispenser",
  "dropper",
  "furnace",
  "lit_furnace",
  "hopper",
  "crafting_table",
  "jukebox",

  // ===== COMMAND =====
  "command_block",

  // ===== COMPARATORS / REPEATERS =====
  "unpowered_comparator",
  "powered_comparator",
  "unpowered_repeater",
  "powered_repeater",

  // ===== REDSTONE =====
  "lever",
  "redstone_torch",
  "lit_redstone_torch",
  "redstone_ore",
  "lit_redstone_ore",
  "daylight_detector",

  // ===== ENCHANTING =====
  "enchanting_table",
  "end_portal_frame",

  // ===== DECORATION =====
  "flower_pot",
  "farmland",
  "tnt",
  "dragon_egg",
  "noteblock",

  // ===== SIGNS =====
  "standing_sign",
  "wall_sign",

  // ===== OTHER =====
  "skull"
};
```

This is reduced from 135 entries to ~44 entries (removed ~91 entries that don't exist as blocks in 1.8.9).

**Test strategy:** JUnit. Call `Block.getBlockFromName` on each entry, verify non-null (the name exists in 1.8.9).

Wait, actually some names in the 1.8.9 registry might need the `minecraft:` prefix or be named differently than we expect. Let me just test the names by resolving them in init() and assert the interactableBlocks set is non-empty. JUnit.

**Steps:**
1. [ ] Create `InteractableBlocks.java` with the pruned `NAMES` array.
2. [ ] In `BlockInfo.init()`, iterate `NAMES`, resolve via `Block.getBlockFromName(name)`, add non-null IDs to `interactableBlocks`.
3. [ ] JUnit: assert that `BlockInfo.interactableBlocks` is not empty after init, and contains known entries like chest, furnace, crafting_table IDs.
4. [ ] JUnit: assert that removed entries (campfire, barrel, etc.) are NOT in the set.
5. [ ] Commit `feat(p1): InteractableBlocks pruned for 1.8.9`.

---

## TASK 1.9 — CustomBlockEvents (Forge event + tick-counter settled debounce)

**Source:** `C:\Users\JasonZ\mcpf-src\src\customBlockEvents.ts` (entire file).

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\CustomBlockEvents.java`
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\SettledBlockEvent.java`

**Files to modify (Mixin):**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\mixin\WorldMixin.java` (new)
- `C:\Users\JasonZ\DinoPath\src\main\resources\mixins.dinopath.json` (new)

**Goal:** Provide block-update observation and a "settled" debounce mechanism using real client ticks.

**Architecture:**
1. **Mixin** into `net.minecraft.world.World.setBlockState(BlockPos pos, IBlockState newState, int flags)` to fire a block-update callback.
2. **CustomBlockEvents** singleton: listeners can register for block updates at positions. Uses a tick-counter debounce: when a block change arrives, record `pos → { tick: currentTick, pending: true }`. On each `ClientTickEvent`, check all positions; if a position has had no updates for >= 2 ticks (configurable), fire the settled callback and mark as settled.
3. **SettledBlockEvent**: a custom Forge event fired when a position settles.
4. **Chunk load**: subscribe to `ChunkEvent.Load` → clear affected positions / fire callback.

**Mixin (World.setBlockState):**

```java
@Mixin(net.minecraft.world.World.class)
public abstract class WorldMixin {
  @Inject(method = "setBlockState(Lnet/minecraft/util/BlockPos;Lnet/minecraft/block/state/IBlockState;I)Z",
          at = @At("HEAD"))
  private void onSetBlockState(BlockPos pos, IBlockState newState, int flags, CallbackInfoReturnable<Boolean> cir) {
    World world = (World)(Object)this;
    IBlockState oldState = world.getBlockState(pos);
    if (oldState.getBlock() != newState.getBlock() || oldState.getBlock().getMetaFromState(oldState) != newState.getBlock().getMetaFromState(newState)) {
      CustomBlockEvents.INSTANCE.onBlockChanged(pos, oldState, newState);
    }
  }
}
```

Wait — the Mixin in 1.8.9 targets `net.minecraft.world.World`. But we're in a Forge environment — does `@Inject` work? In Mixin 0.7.11, yes. The target method has signature `setBlockState(BlockPos, IBlockState, int) → boolean`.

Actually, we need `@At("HEAD")` and `@At("RETURN")` — HEAD fires before the block actually changes, RETURN fires after. We want AFTER, so `@At("RETURN")` and check `cir.getReturnValue() == true`.

But we also need to know OLD state. In `@At("RETURN")`, the old state is no longer accessible (the world already changed). We need `@At("HEAD")` to capture old state and store it, then `@At("RETURN")` to fire.

Easier: just use `@At("HEAD")` and capture old state from world.getBlockState(pos) — at HEAD, the block hasn't changed yet, so we get the OLD state, and `newState` is what it's changing TO. This gives us both old and new.

Actually, at HEAD, we can read `world.getBlockState(pos)` which gives the OLD state. The parameter `newState` is about to become the new state. Good.

**CustomBlockEvents class:**

```java
public class CustomBlockEvents {
  public static final CustomBlockEvents INSTANCE = new CustomBlockEvents();

  // Position → pending update tracker
  private final Map<BlockPos, PendingUpdate> pendingUpdates = new HashMap<>();
  private int currentTick = 0;

  private CustomBlockEvents() {}

  public void onClientTick() {
    currentTick++;
    // Check all pending updates for settled condition
    Iterator<Map.Entry<BlockPos, PendingUpdate>> it = pendingUpdates.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<BlockPos, PendingUpdate> entry = it.next();
      PendingUpdate pending = entry.getValue();
      if (currentTick - pending.lastUpdateTick >= pending.settleTicks) {
        // Settled — fire callback
        IBlockState settledState = Minecraft.getMinecraft().theWorld.getBlockState(entry.getKey());
        fireSettled(entry.getKey(), pending.oldState, pending.newState, settledState);
        it.remove();
      }
    }
  }

  // Called from Mixin
  public void onBlockChanged(BlockPos pos, IBlockState oldState, IBlockState newState) {
    // Record the update at this tick
    pendingUpdates.put(pos, new PendingUpdate(oldState, newState, currentTick, 2));
    // Also fire raw block update callback for CacheSyncWorld
    fireBlockUpdate(pos, oldState, newState);
  }

  // Listener management for block updates
  private final List<BlockUpdateListener> blockUpdateListeners = new CopyOnWriteArrayList<>();

  public void registerBlockUpdateListener(BlockUpdateListener listener) {
    blockUpdateListeners.add(listener);
  }

  public void unregisterBlockUpdateListener(BlockUpdateListener listener) {
    blockUpdateListeners.remove(listener);
  }

  private void fireBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState) {
    for (BlockUpdateListener listener : blockUpdateListeners) {
      listener.onBlockUpdate(pos, oldState, newState);
    }
  }

  // Settled listener management
  private final List<SettledBlockUpdateListener> settledListeners = new CopyOnWriteArrayList<>();

  public void registerSettledListener(SettledBlockUpdateListener listener) {
    settledListeners.add(listener);
  }

  public void unregisterSettledListener(SettledBlockUpdateListener listener) {
    settledListeners.remove(listener);
  }

  private void fireSettled(BlockPos pos, IBlockState oldState, IBlockState newState, IBlockState settledState) {
    for (SettledBlockUpdateListener listener : settledListeners) {
      listener.onSettledBlockUpdate(pos, oldState, newState, settledState);
    }
  }

  // Chunk load → clear all pending updates for that chunk's positions
  @SubscribeEvent
  public void onChunkLoad(ChunkEvent.Load event) {
    Chunk chunk = event.getChunk();
    int chunkX = chunk.xPosition;
    int chunkZ = chunk.zPosition;
    pendingUpdates.keySet().removeIf(pos ->
      (pos.getX() >> 4) == chunkX && (pos.getZ() >> 4) == chunkZ);
  }

  // Data structure
  private static class PendingUpdate {
    final IBlockState oldState;
    final IBlockState newState;
    final int lastUpdateTick;
    final int settleTicks;

    PendingUpdate(IBlockState oldState, IBlockState newState, int tick, int settleTicks) {
      this.oldState = oldState;
      this.newState = newState;
      this.lastUpdateTick = tick;
      this.settleTicks = settleTicks;
    }
  }

  @FunctionalInterface
  public interface BlockUpdateListener {
    void onBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState);
  }

  @FunctionalInterface
  public interface SettledBlockUpdateListener {
    void onSettledBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState, IBlockState settledState);
  }
}
```

**CacheSyncWorld integration:**
```java
// In CacheSyncWorld constructor:
CustomBlockEvents.INSTANCE.registerBlockUpdateListener((pos, oldState, newState) -> {
  String key = pos.getX() + ":" + pos.getY() + ":" + pos.getZ();
  blockInfoCache.invalidate(key);
});
```

**Forge event registration:**
```java
// In DinoPathMod:
@SubscribeEvent
public void onClientTick(ClientTickEvent event) {
  if (event.phase == TickEvent.Phase.END) {
    CustomBlockEvents.INSTANCE.onClientTick();
  }
}
```

**Mixin config (`mixins.dinopath.json`):**
```json
{
  "required": true,
  "minVersion": "0.7.11",
  "package": "com.dino.core.mixin",
  "compatibilityLevel": "JAVA_8",
  "client": [
    "WorldMixin"
  ]
}
```

**1.8.9 adaptations:**
- No `ScheduledExecutorService` — use tick-counter (`currentTick++` on each `ClientTickEvent`).
- No `bot.on('blockUpdate', ...)` — use Mixin + `CustomBlockEvents` listeners.
- TS `settleMs: 75` → convert to ticks: 75ms / 50ms ≈ 2 ticks. Use `settleTicks = 2` as default.
- TS `settleMs: 500` for predicate variant → ~10 ticks. Use `settleTicks = 10`.

**Test strategy:** IN-GAME VERIFICATION.
1. Place a block. Break it. Verify that `CustomBlockEvents.INSTANCE` fires a settled callback after 2 ticks with the correct new block (air).
2. Place a block, rapidly break and re-place it. Verify the settled event fires only once, after the final placement stabilises.
3. Verify that `ChunkEvent.Load` clears pending updates (by moving to an unloaded area and back).
4. Verify that `CacheSyncWorld` cache is invalidated when a block changes (a subsequent `getBlockInfo` returns the new block info, not the old cached one).

**Steps:**
1. [ ] Create `WorldMixin.java` with `@Inject` at `setBlockState` HEAD.
2. [ ] Create `mixins.dinopath.json` referencing the mixin.
3. [ ] Create `CustomBlockEvents.java` with the singleton, tick counter, pending updates map, settled debounce.
4. [ ] Add `onClientTick` subscription dispatch in `DinoPathMod` (or create a new event handler class).
5. [ ] Create `SettledBlockEvent.java` (custom Forge event) — optional; can use functional listeners instead.
6. [ ] Integrate with CacheSyncWorld: register block update listener to invalidate cache.
7. [ ] IN-GAME VERIFICATION: break a block, verify settled callback fires.
8. [ ] IN-GAME VERIFICATION: rapid break/place, verify single settled callback at end.
9. [ ] Commit `feat(p1): CustomBlockEvents with Mixin + tick-counter settled debounce`.

---

## TASK 1.10 — WorldUtils.fasterGetBlock (full-port completeness)

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\world\utils.ts` (single function `fasterGetBlock`).

**Files to create:**
- `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\world\WorldUtils.java`

**Goal:** Port the `fasterGetBlock` chunk-column direct-access method for completeness. Documented as equivalent to native `getBlockState`.

**TS source:**
```js
export function fasterGetBlock (this: Bot['world'], pos: Vec3): Block {
  const cX = pos.x >> 4
  const cZ = pos.z >> 4
  const colKey = `${cX},${cZ}`
  const col = (this.async as any).columns[colKey]
  if (col == null) return null
  const colPos = new Vec3(pos.x & 0xf, pos.y, pos.z & 0xf).floor()
  const ret1 = col.getBlock(colPos)
  ret1.position = pos
  return ret1
}
```

**1.8.9 adaptation:**
```java
public final class WorldUtils {
  private WorldUtils() {} // utility class

  /**
   * Direct chunk-column access for getBlock.
   * Ported for completeness from utils.ts.
   * Equivalent to {@code world.getBlockState(pos).getBlock()}
   * but uses the internal chunk directly.
   */
  public static IBlockState fasterGetBlock(WorldClient world, BlockPos pos) {
    int chunkX = pos.getX() >> 4;
    int chunkZ = pos.getZ() >> 4;

    // In 1.8.9, getChunkFromChunkCoords loads or returns the chunk
    Chunk chunk = world.getChunkFromChunkCoords(chunkX, chunkZ);
    if (chunk == null || !chunk.isLoaded()) return null;

    int subX = pos.getX() & 0xF;
    int subZ = pos.getZ() & 0xF;
    int subY = pos.getY();

    // Note: 1.8.9 chunk Y range is 0-255, stored in ExtendedBlockStorage[]
    // getBlockState already handles this internally.
    return chunk.getBlockState(new BlockPos(subX, subY, subZ));
  }
}
```

**1.8.9 adaptations:**
- TS accesses `(this.async as any).columns[colKey]` (mineflayer's internal chunk column storage). Java accesses `world.getChunkFromChunkCoords(x, z)` which returns a `Chunk` directly.
- TS returns a prismarine `Block` object. Java returns `IBlockState`.
- `pos.x & 0xf` → `pos.getX() & 0xF` (bitwise same).
- `pos.y` is used directly (1.8.9 doesn't have a Y limit per subchunk; the internal `getBlockState` on Chunk handles the storage array index).

**Test strategy:** IN-GAME VERIFICATION. Call `fasterGetBlock` for a known position and compare with `world.getBlockState(pos)`. They should return the same block. Also called from `CacheSyncWorld` methods as an alternative path (though default path uses `world.getBlockState`).

**Documentation:** Add Javadoc stating this is functionally equivalent to `world.getBlockState(pos)` but uses direct chunk access. Ported for completeness from the TS source.

**Steps:**
1. [ ] Create `WorldUtils.java` with `fasterGetBlock` method.
2. [ ] Add Javadoc noting full-port completeness.
3. [ ] IN-GAME VERIFICATION: call both `fasterGetBlock` and `world.getBlockState`, verify they return the same block for several positions.
4. [ ] Commit `feat(p1): WorldUtils.fasterGetBlock (full-port completeness)`.

---

## Definition of Done (DoD) verification checklist

Before marking P1 complete, verify ALL of the following in-game:

- [ ] **BlockInfo correctness (JUnit):** `BlockInfoTest` passes for all test cases (stone, air, water, ladder, web, sand, carpet, fence).
- [ ] **BlockInfo correctness (in-game):** Place each of these blocks and verify via debug command:
  - Air: physical=false, walkthrough=true, liquid=false, height=pos.y, solidFull=false
  - Stone: physical=true, walkthrough=false, liquid=false, climbable=false, height=pos.y+1, solidFull=true
  - Slab (stone bottom): physical=true, walkthrough=false, height=pos.y+0.5, solidFull=false
  - Stair: physical=true, walkthrough=false, height>pos.y+0.5, solidFull=false
  - Fence: physical=true, walkthrough=false, height>pos.y+1, solidFull=false
  - Ladder: physical=true, walkthrough=true, climbable=true, height=pos.y+1
  - Water (source): physical=false, walkthrough=true, liquid=true, height=pos.y+1
  - Carpet: physical=false, walkthrough=true, height=pos.y+~(0.0625), solidFull=false
  - Soul sand: physical=true, walkthrough=false, height=pos.y+0.875 (14/16), solidFull=false
- [ ] **Raycast parity:** `raycast` returns same result as `world.rayTraceBlocks` for:
  - Direct line-of-sight to stone block
  - Looking at air (no hit)
  - Looking into water (hit depends on flags, should hit with stopOnLiquid=false)
- [ ] **Block-update settled event:** Break a stone block → after 2 ticks, settled callback fires with `newState = Blocks.air`.
- [ ] **Cache invalidation:** After breaking a block, `CacheSyncWorld.getBlockInfo()` for that position returns the new block info (air), not the old cached stone info.
- [ ] **InteractableBlocks:** `chest`, `furnace`, `crafting_table` are in the set. `campfire`, `barrel` are NOT in the set.
- [ ] **WorldUtils.fasterGetBlock:** Returns same `IBlockState` as `world.getBlockState(pos)` for a test position.

## Test command reference

```bash
# Run pure JUnit tests for BlockInfo sets + derivation
cd /c/Users/JasonZ/DinoPath && ./gradlew test --tests "com.dino.world.BlockInfoTest"

# Full build (compile + test)
cd /c/Users/JasonZ/DinoPath && ./gradlew build
```
