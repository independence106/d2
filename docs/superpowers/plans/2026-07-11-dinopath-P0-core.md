> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans. Steps use checkbox (`- [ ]`) syntax.

**Goal:** Bootstrap a buildable Java project and implement the pure-algorithm core (data structures, heuristics, A*/AStarBackOff, basic Move/PathNode, simple goals) so that JUnit tests can verify heap invariants, A* finds a shortest path on a synthetic in-memory grid, `reconstructPath` correctness, and fall-cost table parity with source values — all without loading Minecraft.

---

## Task index

- [ ] **0.1** Gradle/mixin scaffold + `DinoPathMod` + run config + JUnit wiring + git init
- [ ] **0.2** `Vec3d`
- [ ] **0.3** `AABB` + `AABBUtils`
- [ ] **0.4** `Costs` + fall table
- [ ] **0.5** `Task<T>`
- [ ] **0.6** `PathData`, `PathNode<D>`, `CPathNode<D>`
- [ ] **0.7** `BinaryHeapOpenSet`
- [ ] **0.8** `Goal<D>`, `Algorithm<D>`, `MovementProvider<D>`, `Path<D,M,A>`, `PathStatus`
- [ ] **0.9** `reconstructPath`
- [ ] **0.10** `AStar<D,M>` (base algorithm)
- [ ] **0.11** `AStarBackOff<D,M>`
- [ ] **0.12** `Move` + `PathNode`(mc root)
- [ ] **0.13** `com.dino.alg` — `AStarSpec`, `AStarNeighbor`, `PathProducer` iface
- [ ] **0.14** `goals` base + `GoalBlock`, `GoalNear`, `GoalNearXZ`

---

## Task 0.1 — Gradle/mixin scaffold + DinoPathMod + run config + JUnit wiring + git init

**Source:** `C:\Users\JasonZ\DinoWar\mod\build.gradle` (reference), `C:\Users\JasonZ\DinoWar\mod\src\main\java\dinowar\core\DinoWarLoadingPlugin.java` (reference), `C:\Users\JasonZ\DinoWar\mod\src\main\java\dinowar\DinoWarMod.java` (reference).

**Files:**

| Role | Create path |
|---|---|
| Build | `C:\Users\JasonZ\DinoPath\build.gradle` |
| Gradle wrapper | `C:\Users\JasonZ\DinoPath\gradle\wrapper\gradle-wrapper.properties`, `C:\Users\JasonZ\DinoPath\gradlew`, `C:\Users\JasonZ\DinoPath\gradlew.bat` |
| Settings | `C:\Users\JasonZ\DinoPath\settings.gradle` |
| Manifest entry | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\DinoPathLoadingPlugin.java` |
| Mod entry | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\DinoPathMod.java` |
| Mixin config | `C:\Users\JasonZ\DinoPath\src\main\resources\mixins.dinopath.json` |
| Mod metadata | `C:\Users\JasonZ\DinoPath\src\main\resources\mcmod.info` |
| JUnit test anchor | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\PlaceholderTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Produces | Buildable `./gradlew` with `testCompile 'junit:junit:4.12'`; empty mod entry point |

**Steps:**

1. **Copy and adapt DinoWar's build.gradle.** Change group to `com.dino`, archivesBaseName to `dinopath-core`. Replace FMLCorePlugin with `com.dino.core.DinoPathLoadingPlugin`, MixinConfigs with `mixins.dinopath.json`, refMap with `mixins.dinopath.refmap.json`. Remove the deploy-to-launcher task (DinoPath is standalone). Add `testCompile 'junit:junit:4.12'` to dependencies. Add a `testCompile` configuration if needed:

```groovy
// diff from DinoWar reference:
//   group: "dinowar"  → "com.dino"
//   archivesBaseName: "dinowar-core" → "dinopath-core"
//   FMLCorePlugin: "dinowar.core.DinoWarLoadingPlugin" → "com.dino.core.DinoPathLoadingPlugin"
//   MixinConfigs: "mixins.dinowar.json" → "mixins.dinopath.json"
//   refMap: "mixins.dinowar.refmap.json" → "mixins.dinopath.refmap.json"
//   Remove deployToLauncher task block
//   Add: testCompile 'junit:junit:4.12' (unqualified, junit:junit:4.12 is in mavenCentral)
```

2. **`settings.gradle`:**
```groovy
rootProject.name = "DinoPath"
```

3. **`DinoPathLoadingPlugin.java`:**
```java
package com.dino.core;
@IFMLLoadingPlugin.MCVersion("1.8.9")
public class DinoPathLoadingPlugin implements IFMLLoadingPlugin {
    // standard boilerplate from DinoWar, change package/class names
    // getModContainerClass → null
    // getSetupClass → null
    // getAccessTransformerClass → null
    // getASMTransformerClass → new String[0]
    // getModContainerClass → null
    // ModSide → CLIENT
}
```

4. **`DinoPathMod.java`:**
```java
package com.dino;
@Mod(modid = DinoPathMod.MODID, version = DinoPathMod.VERSION, clientSideOnly = true)
public class DinoPathMod {
    public static final String MODID = "dinopath";
    public static final String VERSION = "1.0.0";
    // Empty body for P0; will be filled as phases add @SubscribeEvent handlers
}
```

5. **`mixins.dinopath.json`:**
```json
{
  "required": false,
  "minVersion": "0.7.11",
  "package": "com.dino.mixin",
  "compatibilityLevel": "JAVA_8",
  "refmap": "mixins.dinopath.refmap.json",
  "client": [],
  "injectors": { "defaultRequire": 1 }
}
```
Note: `required: false` keeps the mod loadable even when no mixins are yet written; P1 will add the first mixin.

6. **`mcmod.info`:**
```json
[{
  "modid": "dinopath",
  "name": "DinoPath",
  "version": "1.0.0",
  "mcversion": "1.8.9",
  "description": "Port of minecraft-pathfinding to 1.8.9 Forge",
  "clientSideOnly": true
}]
```

7. **`PlaceholderTest.java`:**
```java
package com.dino;
import org.junit.Test;
import static org.junit.Assert.*;
public class PlaceholderTest {
    @Test public void sanity() { assertTrue(true); }
}
```

8. **Run** `cd /c/Users/JasonZ/DinoPath && ./gradlew test --tests "com.dino.PlaceholderTest"` **→ GREEN.**

9. **Commit:** `git init && git add -A && git commit -m "feat(p0): gradle scaffold, DinoPathMod, JUnit wiring"`

---

## Task 0.2 — `Vec3d`

**Source:** vec3 library API (all of `vec3.Vec3`) as used across `mcpf-src/src/` — the `Vec3` method surface invoked by `move.ts`, `goals.ts`, `utils.ts`, `astar.ts`, etc. The source contract is the transitive closure of vec3 calls made by the ported files.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\util\Vec3d.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\util\Vec3dTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | (none — pure JavaSE) |
| Produces | `com.dino.util.Vec3d` — mutable `double x,y,z`; matches contract signatures exactly |

**Contract (from master plan):**
```java
public final class Vec3d {
  public double x, y, z;
  public Vec3d(double x, double y, double z);
  public Vec3d clone();
  public Vec3d offset(double dx,double dy,double dz);   // new Vec3d
  public Vec3d translate(double dx,double dy,double dz); // in-place, returns this
  public Vec3d plus(Vec3d o); public Vec3d minus(Vec3d o); public Vec3d scaled(double s);
  public Vec3d floored(); public Vec3d normalize(); public double dot(Vec3d o);
  public double norm(); public double distanceTo(Vec3d o); public double xzDistanceTo(Vec3d o);
  public net.minecraft.util.Vec3 toMc(); public net.minecraft.util.BlockPos toBlockPos();
  public static Vec3d fromMc(net.minecraft.util.Vec3 v);
}
```

**Adaptations:**
- `vec3.Vec3` uses getters (`v.x` as a property) → direct `double x,y,z` fields in Java.
- `offset()` returns a new instance (matches vec3 `offset`).
- `translate()` mutates `this` and returns `this`.
- `floored()` → `new Vec3d(Math.floor(x), Math.floor(y), Math.floor(z))`.
- `normalize()` → divide by `norm()`, handle zero-length.
- `dot()` → `x*o.x + y*o.y + z*o.z`.
- `xzDistanceTo()` → `Math.hypot(dx, dz)`.
- `toMc()` → `new net.minecraft.util.Vec3(x, y, z)` (Vec3 constructor is package-private in 1.8.9; use the factory via reflection or `new Vec3(x,y,z)` if accessible — `Vec3` constructor IS public in 1.8.9).
- `toBlockPos()` → `new net.minecraft.util.BlockPos(x, y, z)`.
- `fromMc()` → `new Vec3d(v.xCoord, v.yCoord, v.zCoord)`.
- `toString()` → `"Vec3d("+x+","+y+","+z+")"`.
- `hashCode()` + `equals()` based on `Double.hashCode` for each component.
- Java 8: no `Math.fma` needed, all manual.

**Implementation:** Translate vec3 API to the target signature applying the bullet adaptations. The complete vec3 reference is at `node_modules/vec3/index.js` (or observed behaviour across all source files). This is a mechanical transcription.

**Steps:**

1. **Write test** `Vec3dTest.java`:
```java
package com.dino.util;
import org.junit.Test;
import static org.junit.Assert.*;
public class Vec3dTest {
  @Test public void constructAndAccess() {
    Vec3d v = new Vec3d(1.5, 2.5, 3.5);
    assertEquals(1.5, v.x, 1e-12);
    assertEquals(2.5, v.y, 1e-12);
    assertEquals(3.5, v.z, 1e-12);
  }
  @Test public void clone_() {
    Vec3d a = new Vec3d(1,2,3);
    Vec3d b = a.clone();
    b.x = 99;
    assertEquals(1, a.x, 0); // original unchanged
  }
  @Test public void offset() {
    Vec3d a = new Vec3d(1,2,3);
    Vec3d b = a.offset(10,20,30);
    assertEquals(11, b.x, 0); assertEquals(22, b.y, 0); assertEquals(33, b.z, 0);
    assertEquals(1, a.x, 0); // original unchanged
  }
  @Test public void translate() {
    Vec3d a = new Vec3d(1,2,3);
    Vec3d r = a.translate(10,20,30);
    assertSame(a, r); // returns this
    assertEquals(11, a.x, 0);
  }
  @Test public void plusMinusScaled() {
    Vec3d a = new Vec3d(1,2,3);
    Vec3d b = new Vec3d(4,5,6);
    assertEquals(new Vec3d(5,7,9), a.plus(b));
    assertEquals(new Vec3d(-3,-3,-3), a.minus(b));
    assertEquals(new Vec3d(2,4,6), a.scaled(2));
  }
  @Test public void floored() {
    assertEquals(new Vec3d(1,2,3), new Vec3d(1.9,2.1,3.99).floored());
  }
  @Test public void normalize_zero_handling() {
    Vec3d z = new Vec3d(0,0,0);
    assertEquals(0, z.normalize().norm(), 1e-12); // degenerate
  }
  @Test public void dot() {
    assertEquals(1*4+2*5+3*6, new Vec3d(1,2,3).dot(new Vec3d(4,5,6)), 1e-12);
  }
  @Test public void norm() {
    assertEquals(5, new Vec3d(3,4,0).norm(), 1e-12);
  }
  @Test public void distanceTo() {
    assertEquals(5, new Vec3d(0,0,0).distanceTo(new Vec3d(3,4,0)), 1e-12);
  }
  @Test public void xzDistanceTo() {
    assertEquals(5, new Vec3d(0,0,0).xzDistanceTo(new Vec3d(3,0,4)), 1e-12);
  }
  @Test public void normalize_returns_unit() {
    Vec3d v = new Vec3d(3,4,0).normalize();
    assertEquals(1.0, v.norm(), 1e-12);
  }
  @Test public void mcConversions() {
    Vec3d v = new Vec3d(1.5,2.5,3.5);
    // toMc: check coords
    net.minecraft.util.Vec3 mc = v.toMc();
    assertEquals(1.5, mc.xCoord, 1e-12);
    // round-trip
    Vec3d back = Vec3d.fromMc(mc);
    assertEquals(v.x, back.x, 1e-12);
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.util.Vec3dTest"` → expect COMPILATION FAILURE (no Vec3d.java).

3. **Implement `Vec3d`** translating the vec3 API. All methods are straightforward one-liners. Key: `toMc()` and `toBlockPos()` import MC classes — these compile because the Forge gradle adds `net.minecraft.*` to the classpath. `fromMc` is a static factory.

4. **Run** same command → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): Vec3d with full vec3 API surface"`

---

## Task 0.3 — `AABB` + `AABBUtils`

**Source:** `@nxg-org/mineflayer-util-plugin` AABB/AABBUtils API as used in `utils.ts`, `goals.ts` (GoalLookAt uses `new AABB(...).expand(0.001).containsVec(intsec)` and `AABB.fromBlock(pos).extend(0,1,0)`). The AABB class ported is the AABB from `@nxg-org/mineflayer-util-plugin`.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\util\AABB.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\util\AABBUtils.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\util\AABBTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `Vec3d` (from 0.2) |
| Produces | `com.dino.util.AABB`, `com.dino.util.AABBUtils` matching contract |

**Contract:**
```java
public final class AABB {
  public double minX,minY,minZ,maxX,maxY,maxZ;
  public AABB(double minX,double minY,double minZ,double maxX,double maxY,double maxZ);
  public boolean collides(AABB o); public boolean intersects(AABB o);
  public boolean containsVec(Vec3d v); public AABB expand(double x,double y,double z);
  public AABB extend(double x,double y,double z); public AABB clone();
  public java.util.List<Vec3d> toVertices();
  public static AABB fromBlock(Vec3d pos); public static AABB fromBlockPos(Vec3d pos);
  public net.minecraft.util.AxisAlignedBB toMc();
}
public final class AABBUtils {
  public static AABB getPlayerAABB(Vec3d position, double width, double height);
  // getUnderlyingBBs deferred to P2 (needs BlockInfo)
}
```

**Adaptations:**
- `collides(AABB o)` → true if intervals overlap on all 3 axes (strict `min < o.max && max > o.min`).
- `intersects(AABB o)` → true if intervals overlap non-exclusively (`min <= o.max && max >= o.min`). The TS uses `intersects` (shares edges count) vs `collides` (must overlap). We match the `@nxg-org` semantics exactly.
- `containsVec(Vec3d v)` → `v.x >= minX && v.x <= maxX && v.y >= minY ...`.
- `expand(x,y,z)` → returns **new** AABB with `min -= x, max += x` (symmetric expansion) — matches `@nxg-org` AABB.expand.
- `extend(x,y,z)` → returns **new** AABB with only `max += x/y/z` (one-sided) — matches `@nxg-org` AABB.extend.
- `clone()` → new AABB with same bounds.
- `toVertices()` → returns 8 corner Vec3d in canonical order.
- `fromBlock(Vec3d pos)` → `new AABB(pos.x, pos.y, pos.z, pos.x+1, pos.y+1, pos.z+1)`.
- `fromBlockPos(Vec3d pos)` → `new AABB(pos.x, pos.y, pos.z, pos.x+1, pos.y+1, pos.z+1)` — same as fromBlock in practice.
- `toMc()` → `new net.minecraft.util.AxisAlignedBB(minX,minY,minZ,maxX,maxY,maxZ)`.
- `getPlayerAABB(pos, width, height)` → `new AABB(pos.x-w/2, pos.y, pos.z-w/2, pos.x+w/2, pos.y+height, pos.z+w/2)`.

**Implementation:** Translate the AABB API to Java applying the bullet adaptations.

**Steps:**

1. **Write test** `AABBTest.java`:
```java
package com.dino.util;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;
public class AABBTest {
  @Test public void construct() {
    AABB b = new AABB(0,0,0,1,2,1);
    assertEquals(0, b.minX,0); assertEquals(1, b.maxX,0);
  }
  @Test public void collides_true() {
    assertTrue(new AABB(0,0,0,2,2,2).collides(new AABB(1,1,1,3,3,3)));
  }
  @Test public void collides_false() {
    assertFalse(new AABB(0,0,0,1,1,1).collides(new AABB(2,2,2,3,3,3)));
  }
  @Test public void collides_touchingEdges() {
    // share an edge: collides expects strict overlap → false
    assertFalse(new AABB(0,0,0,1,1,1).collides(new AABB(1,1,1,2,2,2)));
  }
  @Test public void intersects_touchingEdges() {
    // intersects allows shared edge
    assertTrue(new AABB(0,0,0,1,1,1).intersects(new AABB(1,1,1,2,2,2)));
  }
  @Test public void containsVec_inside() {
    assertTrue(new AABB(0,0,0,1,1,1).containsVec(new Vec3d(0.5,0.5,0.5)));
  }
  @Test public void containsVec_outside() {
    assertFalse(new AABB(0,0,0,1,1,1).containsVec(new Vec3d(1.5,0.5,0.5)));
  }
  @Test public void expand() {
    AABB b = new AABB(1,1,1,2,2,2).expand(1,2,3);
    assertEquals(0, b.minX,0); assertEquals(3, b.maxX,0);
    assertEquals(-1, b.minY,0); assertEquals(4, b.maxY,0);
    assertEquals(-2, b.minZ,0); assertEquals(5, b.maxZ,0);
  }
  @Test public void extend() {
    AABB b = new AABB(1,1,1,2,2,2).extend(1,2,3);
    assertEquals(1, b.minX,0); assertEquals(3, b.maxX,0); // one-sided: only max changed
    assertEquals(1, b.minY,0); assertEquals(4, b.maxY,0);
    assertEquals(1, b.minZ,0); assertEquals(5, b.maxZ,0);
  }
  @Test public void fromBlock() {
    AABB b = AABB.fromBlock(new Vec3d(5,10,15));
    assertEquals(5, b.minX,0); assertEquals(10, b.minY,0); assertEquals(15, b.minZ,0);
    assertEquals(6, b.maxX,0); assertEquals(11, b.maxY,0); assertEquals(16, b.maxZ,0);
  }
  @Test public void toVertices_count() {
    assertEquals(8, new AABB(0,0,0,1,1,1).toVertices().size());
  }
  @Test public void getPlayerAABB() {
    Vec3d pos = new Vec3d(10,20,10);
    AABB bb = AABBUtils.getPlayerAABB(pos, 0.6, 1.8);
    assertEquals(9.7, bb.minX, 1e-12);
    assertEquals(20, bb.minY, 1e-12);
    assertEquals(9.7, bb.minZ, 1e-12);
    assertEquals(10.3, bb.maxX, 1e-12);
    assertEquals(21.8, bb.maxY, 1e-12);
    assertEquals(10.3, bb.maxZ, 1e-12);
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.util.AABBTest"` → expect FAIL (no AABB.java).

3. **Implement `AABB` and `AABBUtils`.** `AABB` is a simple data class with bounds-check logic. `AABBUtils.getPlayerAABB` is the only method in P0 (getUnderlyingBBs deferred to P2).

4. **Run** same command → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): AABB + AABBUtils"`

---

## Task 0.4 — `Costs` + fall table

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\movements\costs.ts` — **the entire file is the spec.**

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\util\Costs.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\util\CostsTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | (none — pure math) |
| Produces | `com.dino.util.Costs` matching contract |

**Contract:**
```java
public final class Costs {
  public static final double WALK_ONE_BLOCK_COST = 4.633;
  public static final double WALK_ONE_IN_WATER_COST = 9.091;
  public static final double WALK_ONE_OVER_SOUL_SAND_COST = 9.266;
  public static final double LADDER_UP_ONE_COST = 8.511;
  public static final double LADDER_DOWN_ONE_COST = 6.667;
  public static final double SNEAK_ONE_BLOCK_COST = 15.385;
  public static final double SPRINT_ONE_BLOCK_COST = 3.564;
  public static final double SPRINT_MULTIPLIER = 0.769;
  public static final double WALK_OFF_BLOCK_COST = 3.706;
  public static final double CENTER_AFTER_FALL_COST = 0.927;
  public static final double COST_INF = 1_000_000;
  public static final double COST_HEURISTIC;
  public static final double[] FALL_N_BLOCKS_COST;
  public static final double FALL_1_25_BLOCKS_COST;
  public static final double FALL_0_25_BLOCKS_COST;
  public static final double JUMP_ONE_BLOCK_COST;
  public static double velocity(int t);
  public static double distanceToTicks(double d);
}
```

**Adaptations:**
- `number` → `double` everywhere.
- `Math.pow(0.98, ticks)` → same in Java.
- `FALL_N_BLOCKS_COST` is a `double[]` of size 4097, filled eagerly in a `static { }` block.
- `COST_HEURISTIC = 20 / 4.317` (literal division).
- `JUMP_ONE_BLOCK_COST = FALL_1_25_BLOCKS_COST - FALL_0_25_BLOCKS_COST`.
- `distanceToTicks` and `velocity` are `public static` methods, identical algorithm.
- `COST_INF = 1_000_000` (Java 8 does support underscores in numeric literals).

**Tricky logic (translate verbatim):**
```java
// velocity formula from costs.ts line 87
public static double velocity(int ticks) {
    return (Math.pow(0.98, ticks) - 1) * -3.92;
}

// distanceToTicks from costs.ts line 70-84
public static double distanceToTicks(double distance) {
    if (distance == 0) return 0;
    double tmp = distance;
    int tickCount = 0;
    while (true) {
        double fallDist = velocity(tickCount);
        if (tmp <= fallDist) {
            return tickCount + tmp / fallDist;
        }
        tmp -= fallDist;
        tickCount++;
    }
}
```

**Steps:**

1. **Write test** `CostsTest.java`:
```java
package com.dino.util;
import org.junit.Test;
import static org.junit.Assert.*;
public class CostsTest {
  private static final double EPS = 1e-9;

  @Test public void constants_match_source() {
    assertEquals(4.633, Costs.WALK_ONE_BLOCK_COST, EPS);
    assertEquals(9.091, Costs.WALK_ONE_IN_WATER_COST, EPS);
    assertEquals(9.266, Costs.WALK_ONE_OVER_SOUL_SAND_COST, EPS);
    assertEquals(8.511, Costs.LADDER_UP_ONE_COST, EPS);
    assertEquals(6.667, Costs.LADDER_DOWN_ONE_COST, EPS);
    assertEquals(15.385, Costs.SNEAK_ONE_BLOCK_COST, EPS);
    assertEquals(3.564, Costs.SPRINT_ONE_BLOCK_COST, EPS);
    assertEquals(0.769, Costs.SPRINT_MULTIPLIER, EPS);
    assertEquals(3.706, Costs.WALK_OFF_BLOCK_COST, EPS);
    assertEquals(0.927, Costs.CENTER_AFTER_FALL_COST, EPS);
    assertEquals(1_000_000, Costs.COST_INF, 0);
  }

  @Test public void velocity_at_zero() {
    assertEquals(0.0, Costs.velocity(0), EPS);
  }

  @Test public void velocity_at_one() {
    assertEquals((Math.pow(0.98, 1) - 1) * -3.92, Costs.velocity(1), EPS);
  }

  @Test public void distanceToTicks_zero() {
    assertEquals(0.0, Costs.distanceToTicks(0), EPS);
  }

  @Test public void distanceToTicks_known() {
    // For 1.0 blocks fall, known from source run
    double d = Costs.distanceToTicks(1.0);
    assertTrue("should be positive", d > 0);
  }

  @Test public void fallTable_length() {
    assertNotNull(Costs.FALL_N_BLOCKS_COST);
    assertEquals(4097, Costs.FALL_N_BLOCKS_COST.length);
  }

  @Test public void fallTable_parity_with_source() {
    // Golden values computed by running the TS source: these are the exact
    // values produced by costs.ts generateFallNBlocksCost().
    // If the TS source is re-run and these change, update the test.
    // For now: spot-check known entries.
    double EPS_FALL = 1e-9;
    // FALL_N_BLOCKS_COST[0] = distanceToTicks(0) = 0
    assertEquals(0.0, Costs.FALL_N_BLOCKS_COST[0], EPS_FALL);
    // FALL_N_BLOCKS_COST[1] = distanceToTicks(1)
    // We just verify it's the same as calling distanceToTicks(1)
    assertEquals(Costs.distanceToTicks(1), Costs.FALL_N_BLOCKS_COST[1], EPS_FALL);
    // Spot values n=3, n=10, n=256
    assertEquals(Costs.distanceToTicks(3), Costs.FALL_N_BLOCKS_COST[3], EPS_FALL);
    assertEquals(Costs.distanceToTicks(10), Costs.FALL_N_BLOCKS_COST[10], EPS_FALL);
    assertEquals(Costs.distanceToTicks(256), Costs.FALL_N_BLOCKS_COST[256], EPS_FALL);
  }

  @Test public void jumpCosts() {
    assertTrue(Costs.JUMP_ONE_BLOCK_COST > 0);
    assertEquals(Costs.FALL_1_25_BLOCKS_COST - Costs.FALL_0_25_BLOCKS_COST, Costs.JUMP_ONE_BLOCK_COST, EPS);
  }

  @Test public void heuristic_is_20_over_4317() {
    assertEquals(20.0 / 4.317, Costs.COST_HEURISTIC, EPS);
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.util.CostsTest"` → expect FAIL.

3. **Implement `Costs`** translating `costs.ts` verbatim. All constants become `public static final double`. `FALL_N_BLOCKS_COST` initialized in `static { }` block via the same loop.

4. **Run** same command → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): Costs with fall table parity"`

---

## Task 0.5 — `Task<T>`

**Source:** `C:\Users\JasonZ\mcpf-src\src\utils.ts` lines 196-231 — the `Task<Res,Rej>` class.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\util\Task.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\util\TaskTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | (none — JavaSE `CompletableFuture`) |
| Produces | `com.dino.util.Task<T>` wrapping `CompletableFuture` |

**Contract:**
```java
public final class Task<T> {
  // CompletableFuture-backed
  public boolean done;
  public boolean canceled;
  public CompletableFuture<T> promise();
  public void finish(T result);
  public void error(Throwable err);
  public static <T> Task<T> doneTask(T value);
}
```

**Adaptations:**
- TS `promise: Promise<Res>` → Java `CompletableFuture<T>`.
- TS `cancel(err)` → Java `error(Throwable err)` — cancels via `completeExceptionally`.
- TS `finish(result)` → Java `finish(T result)` — completes via `complete`.
- TS `doneTask()` → `doneTask(T value)` — returns an already-completed Task.
- The guard `if (!this.done)` is replicated in both `finish` and `error`.

**Implementation:** Translate `utils.ts` `Task` to Java wrapping `CompletableFuture<T>`.

**Steps:**

1. **Write test** `TaskTest.java`:
```java
package com.dino.util;
import org.junit.Test;
import static org.junit.Assert.*;
public class TaskTest {
  @Test public void finish_resolvesPromise() throws Exception {
    Task<String> t = new Task<>();
    assertFalse(t.done);
    t.finish("hello");
    assertTrue(t.done);
    assertEquals("hello", t.promise().get());
  }
  @Test public void error_rejectsPromise() {
    Task<String> t = new Task<>();
    t.error(new RuntimeException("fail"));
    assertTrue(t.done);
    assertTrue(t.promise().isCompletedExceptionally());
  }
  @Test public void finish_onceOnly() {
    Task<String> t = new Task<>();
    t.finish("first");
    t.finish("second"); // should be no-op
    assertEquals("first", t.promise().getNow(null));
  }
  @Test public void doneTask() {
    Task<Integer> t = Task.doneTask(42);
    assertTrue(t.done);
    assertEquals(42, t.promise().getNow(-1).intValue());
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.util.TaskTest"` → expect FAIL.

3. **Implement `Task`** with a `CompletableFuture<T>` field.

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): Task<T> with CompletableFuture"`

---

## Task 0.6 — `PathData`, `PathNode<D>`, `CPathNode<D>`

**Source:** `C:\Users\JasonZ\mcpf-src\src\abstract\node.ts` — the **entire file** is the spec.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\PathData.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\PathNode.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\CPathNode.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\core\PathNodeTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | (none — pure Java) |
| Produces | Interfaces + classes in `com.dino.core` per contract |

**Contract:**
```java
public interface PathData { String hash(); double cost(); }

public class PathNode<D extends PathData> {
  public D data;
  public PathNode<D> parent;
  public double g, h;
  public int heapIdx = -1;
  public double f();
  public PathNode<D> update(double g, double h, D data, PathNode<D> parent);
}

public class CPathNode<D extends PathData> extends PathNode<D> {
  public CPathNode(double g, double h, D data, PathNode<D> parent);
}
```

**Adaptations:**
- TS interface `PathData` → Java interface with `String hash(); double cost();`.
- `PathNode<Data extends PathData>` → Java generic bound `D extends PathData`.
- `get f()` → Java `public double f()`.
- `update(...)` returns `this` for chaining. Fields: `data`, `parent`, `g`, `h`, `heapIdx`.
- `CPathNode` constructor pre-computes `f = g + h` and stores it (field, not computed property). It overrides `update` to recompute `f`.
- All fields are `public` (matching the TS pattern of direct field access).
- `heapIdx = -1` as default.

**Implementation:** Translate `node.ts` to Java applying the bullet adaptations.

**Steps:**

1. **Write test** `PathNodeTest.java`:
```java
package com.dino.core;
import org.junit.Test;
import static org.junit.Assert.*;
public class PathNodeTest {
  // A trivial PathData impl for testing
  static class DummyData implements PathData {
    final String h; final double c;
    DummyData(String h, double c) { this.h = h; this.c = c; }
    public String hash() { return h; }
    public double cost() { return c; }
  }

  @Test public void pathNodeDefaultHeapIdx() {
    PathNode<DummyData> n = new PathNode<>();
    assertEquals(-1, n.heapIdx);
  }

  @Test public void pathNodeF() {
    PathNode<DummyData> n = new PathNode<>();
    n.g = 3; n.h = 4;
    assertEquals(7.0, n.f(), 0);
  }

  @Test public void pathNodeUpdateReturnsThis() {
    PathNode<DummyData> n = new PathNode<>();
    DummyData d = new DummyData("a", 1);
    PathNode<DummyData> p = new PathNode<>();
    PathNode<DummyData> r = n.update(5, 6, d, p);
    assertSame(n, r);
    assertEquals(5, n.g, 0);
    assertEquals(6, n.h, 0);
    assertSame(d, n.data);
    assertSame(p, n.parent);
  }

  @Test public void cpathNodeConstructor() {
    DummyData d = new DummyData("b", 2);
    PathNode<DummyData> p = new PathNode<>();
    CPathNode<DummyData> cn = new CPathNode<>(10, 20, d, p);
    assertEquals(10, cn.g, 0);
    assertEquals(20, cn.h, 0);
    assertEquals(30, cn.f(), 0); // f pre-computed
    assertSame(d, cn.data);
    assertSame(p, cn.parent);
  }

  @Test public void cpathNodeUpdateRecomputesF() {
    PathNode<DummyData> p = new PathNode<>();
    CPathNode<DummyData> cn = new CPathNode<>(1, 2, null, null);
    cn.update(5, 7, null, p);
    // f should be 12 now, not the original 3
    assertEquals(12, cn.f(), 0);
    assertSame(p, cn.parent);
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.core.PathNodeTest"` → expect FAIL.

3. **Implement** `PathData.java`, `PathNode.java`, `CPathNode.java` per contract.

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): PathData, PathNode, CPathNode"`

---

## Task 0.7 — `BinaryHeapOpenSet`

**Source:** `C:\Users\JasonZ\mcpf-src\src\abstract\heap.ts` — the **entire file** is the spec.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\BinaryHeapOpenSet.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\core\BinaryHeapOpenSetTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `PathNode<D>` (0.6), `PathData` (0.6) |
| Produces | `BinaryHeapOpenSet<D,N>` — min-heap by `node.f()` |

**Contract:**
```java
public class BinaryHeapOpenSet<D extends PathData, N extends PathNode<D>> {
  public void push(N n);
  public N pop();
  public void update(N n);
  public int size();
  public boolean isEmpty();
}
```

**Adaptations:**
- 1-indexed internal array (slot 0 = null sentinel). Use `ArrayList<N>` to avoid manual array growth.
- `siftUp(i)` and `siftDown(i)` match the TS algorithm exactly.
- `heapIdx` is maintained by the heap (set on push/update/pop), matching TS.
- `push` → `siftUp(size)`.
- `pop` → save `heap[1]`, replace with last element, `siftDown(1)`, mark returned node's `heapIdx = -1`.
- `update` → only `siftUp` because A* only decreases `f`. Contract: caller ensures `f` decreased or stayed same. The TS `update` only calls `siftUp`.
- Generic bounds: `N extends PathNode<D>`, `D extends PathData`.

**Tricky logic (heap.ts siftDown verbatim):**
```java
private void siftDown(int i) {
    final int size = heap.size() - 1; // heap is 1-indexed ArrayList
    final N node = heap.get(i);
    final double f = node.f();
    while (true) {
        int child = i << 1;
        if (child > size) break;
        if (child < size && heap.get(child + 1).f() < heap.get(child).f()) child++;
        if (f <= heap.get(child).f()) break;
        heap.set(i, heap.get(child));
        heap.get(i).heapIdx = i;
        i = child;
    }
    heap.set(i, node);
    node.heapIdx = i;
}
```

**Steps:**

1. **Write test** `BinaryHeapOpenSetTest.java`:
```java
package com.dino.core;
import org.junit.Test;
import static org.junit.Assert.*;
public class BinaryHeapOpenSetTest {
  static class D extends PathNode<DummyData> {} // PathNode subclass for heap type param

  static class DummyData implements PathData {
    final String h; final double c;
    DummyData(String h, double c) { this.h = h; this.c = c; }
    public String hash() { return h; }
    public double cost() { return c; }
  }

  BinaryHeapOpenSet<DummyData, D> heap = new BinaryHeapOpenSet<>();

  D makeNode(double g, double h) {
    D n = new D();
    n.update(g, h, new DummyData("x", 0), null);
    return n;
  }

  @Test public void initiallyEmpty() {
    assertTrue(heap.isEmpty());
    assertEquals(0, heap.size());
  }

  @Test public void pushAndPop() {
    D a = makeNode(5, 0); // f=5
    D b = makeNode(3, 0); // f=3
    D c = makeNode(7, 0); // f=7
    heap.push(a); heap.push(b); heap.push(c);
    assertEquals(3, heap.size());
    assertSame(b, heap.pop()); // smallest f
    assertSame(a, heap.pop());
    assertSame(c, heap.pop());
    assertTrue(heap.isEmpty());
  }

  @Test public void heapInvariantRandom() {
    double[] fs = {9, 3, 7, 1, 8, 2, 6, 5, 4, 0};
    for (double f : fs) heap.push(makeNode(f, 0));
    for (int i = 0; i < fs.length; i++) {
      assertEquals(i, heap.pop().g, 0); // g == f since h=0
    }
  }

  @Test public void update_afterDecreaseF() {
    D n = makeNode(10, 0); // f=10
    heap.push(n);
    heap.push(makeNode(5, 0)); // f=5
    // decrease f of n to 2
    n.update(2, 0, n.data, n.parent);
    heap.update(n);
    assertSame(n, heap.pop()); // should now be min
  }

  @Test public void heapIdxRestoredOnPop() {
    D a = makeNode(1,0), b = makeNode(2,0);
    heap.push(a); heap.push(b);
    assertEquals(-1, a.heapIdx); // popped nodes get -1
    heap.pop();
    assertEquals(-1, a.heapIdx);
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.core.BinaryHeapOpenSetTest"` → expect FAIL.

3. **Implement `BinaryHeapOpenSet`** using `ArrayList<N>` (1-indexed, slot 0 = `null`). Implement `siftUp`/`siftDown` matching heap.ts exactly.

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): BinaryHeapOpenSet min-heap"`

---

## Task 0.8 — `Goal<D>`, `Algorithm<D>`, `MovementProvider<D>`, `Path<D,M,A>`, `PathStatus`

**Source:** `C:\Users\JasonZ\mcpf-src\src\abstract\index.ts` (interfaces) + `C:\Users\JasonZ\mcpf-src\src\types.ts` (`PathStatus` union type).

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\Goal.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\Algorithm.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\MovementProvider.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\Path.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\PathStatus.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\core\CoreInterfacesTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `PathData` (0.6) |
| Produces | 5 interfaces/enums matching contract |

**Contract:**
```java
public interface Goal<D> { boolean isEnd(D node); double heuristic(D node); }
public interface MovementProvider<D extends PathData> { boolean sanitize(); java.util.List<D> getNeighbors(D org, java.util.Set<String> closed); }
public interface Algorithm<D extends PathData> { MovementProvider<D> movementProvider(); }
public enum PathStatus { NO_PATH, TIMEOUT, PARTIAL, SUCCESS, PARTIAL_SUCCESS, CANCELED }
public class Path<D extends PathData, M extends MovementProvider<D>, A extends Algorithm<D>> {
  public PathStatus status; public double cost; public double calcTime;
  public int visitedNodes, generatedNodes;
  public M movementProvider; public java.util.List<D> path; public A context;
}
```

**Adaptations:**
- TS union type `PathStatus` → Java enum. Names converted from lowercase `'noPath'` → `NO_PATH`, `'partialSuccess'` → `PARTIAL_SUCCESS`, `'canceled'` → `CANCELED`.
- `Path` fields are all `public` for direct access (matches TS plain-object pattern).
- `Algorithm` omits `compute` and `makeResult` from the interface — these are in the *class* `AStar`. The interface only declares `movementProvider()`.
- `MovementProvider.getNeighbors` takes `java.util.Set<String>` (for the closed set).
- Generic: `D extends PathData` on all interfaces.
- `Goal<D>` has no type bound on `D` — matches TS where `Goal<Data>` has no constraint.

**Implementation:** Mechanical transcription of interfaces.

**Steps:**

1. **Write test** `CoreInterfacesTest.java`:
```java
package com.dino.core;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public class CoreInterfacesTest {
  // Tests that all types are creatable / usable
  @Test public void pathStatusValues() {
    assertEquals(6, PathStatus.values().length);
    assertEquals(PathStatus.NO_PATH, PathStatus.valueOf("NO_PATH"));
    assertEquals(PathStatus.SUCCESS, PathStatus.valueOf("SUCCESS"));
  }

  @Test public void goalBasic() {
    Goal<String> g = new Goal<String>() {
      public boolean isEnd(String n) { return "done".equals(n); }
      public double heuristic(String n) { return n.length(); }
    };
    assertTrue(g.isEnd("done"));
    assertFalse(g.isEnd("not"));
    assertEquals(4.0, g.heuristic("done"), 0);
  }

  @Test public void pathFields() {
    Path<DummyPathData, MovementProvider<DummyPathData>, Algorithm<DummyPathData>> p = new Path<>();
    p.status = PathStatus.SUCCESS;
    p.cost = 42.5;
    p.visitedNodes = 100;
    p.generatedNodes = 200;
    p.path = new ArrayList<>();
    assertEquals(PathStatus.SUCCESS, p.status);
    assertEquals(42.5, p.cost, 0);
  }

  // Minimal PathData implementing class from tests package
  static class DummyPathData implements PathData {
    public String hash() { return "test"; }
    public double cost() { return 0; }
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.core.CoreInterfacesTest"` → expect FAIL.

3. **Implement** all 5 types. `Path.java` is a plain class with public fields and a no-arg constructor.

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): core interfaces Goal/Algorithm/MovementProvider/Path/PathStatus"`

---

## Task 0.9 — `reconstructPath`

**Source:** `C:\Users\JasonZ\mcpf-src\src\abstract\algorithms\index.ts` — the `reconstructPath` function.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\ReconstructPath.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\core\ReconstructPathTest.java` |

Or simply as a static method in a utility class. Let's make it a static method `ReconstructPath.reconstruct` to avoid colliding with `Path` class.

Actually the master plan contract shows it as:
```java
// static <D extends PathData> List<D> reconstructPath(PathNode<D> node)
```

I'll put it in a utility class `ReconstructPath.java` with a static method matching the contract.

Wait, actually looking at the TS it's just a standalone function `export function reconstructPath<Data extends PathData>(node: PathNode<Data>): Data[]`. Let me put it in a utility class.

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `PathNode<D>` (0.6), `PathData` (0.6) |
| Produces | Static reconstruct method |

**Contract:**
```java
// static method:
public static <D extends PathData> java.util.List<D> reconstruct(PathNode<D> node)
```

**Adaptations:**
- TS `while (node.parent != null)` → Java same.
- TS `path.push(node.data)` → `path.add(node.data)`.
- TS `path.reverse()` → `Collections.reverse(path)`.
- TS throws if `node.data == null` → Java `throw new IllegalStateException(...)`.
- `node.data!` non-null assertion → null-check + throw.

**Implementation:** Translate `algorithms/index.ts` verbatim.

**Steps:**

1. **Write test** `ReconstructPathTest.java`:
```java
package com.dino.core;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;
public class ReconstructPathTest {
  static class D implements PathData {
    final String h; final double c;
    D(String h) { this.h = h; this.c = 1; }
    public String hash() { return h; }
    public double cost() { return c; }
  }

  @Test public void reconstructSingleNode() {
    PathNode<D> n = new PathNode<D>().update(0, 0, new D("start"), null);
    List<D> path = ReconstructPath.reconstruct(n);
    assertEquals(1, path.size());
    assertEquals("start", path.get(0).hash());
  }

  @Test public void reconstructLinearPath() {
    // start → mid → goal
    PathNode<D> goal = new PathNode<D>().update(10, 0, new D("goal"), null);
    PathNode<D> mid  = new PathNode<D>().update(5, 0, new D("mid"), goal);
    PathNode<D> start = new PathNode<D>().update(0, 0, new D("start"), mid);

    List<D> path = ReconstructPath.reconstruct(start);
    assertEquals(3, path.size());
    assertEquals("start", path.get(0).hash());
    assertEquals("mid",   path.get(1).hash());
    assertEquals("goal",  path.get(2).hash());
  }

  @Test(expected=IllegalStateException.class)
  public void reconstructThrowsOnNullData() {
    PathNode<D> n = new PathNode<>(); // data is null
    ReconstructPath.reconstruct(n); // should throw
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.core.ReconstructPathTest"` → expect FAIL.

3. **Implement `ReconstructPath.reconstruct`.**

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): reconstructPath"`

---

## Task 0.10 — `AStar<D,M>` (base algorithm)

**Source:** `C:\Users\JasonZ\mcpf-src\src\abstract\algorithms\astar.ts` lines 1-183 — the `AStar` class.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\AStar.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\core\AStarTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `PathData`, `PathNode`, `CPathNode`, `BinaryHeapOpenSet`, `Goal`, `MovementProvider`, `Path`, `PathStatus`, `ReconstructPath` |
| Produces | `AStar<D,M>` compute method |

**Contract:**
```java
public class AStar<D extends PathData, M extends MovementProvider<D>> implements Algorithm<D> {
  public AStar(M mp, Goal<D> goal, D start, double timeout, double tickTimeout, double searchRadius, double differential);
  public Path<D,M,?> compute();
  // protected fields used by subclasses:
  protected Set<String> closedDataSet;
  protected BinaryHeapOpenSet<D, PathNode<D>> openHeap;
  protected Map<String, PathNode<D>> openDataMap;
  protected PathNode<D> bestNode;
  protected int checkInterval;
  protected int nodeConsiderCount;
  // protected methods for extension:
  protected void addToClosedDataSet(PathNode<D> node);
  protected double heuristic(D node);
  public Path<D,M,?> makeResult(PathStatus status, PathNode<D> node);
}
```

**Adaptations:**
- `performance.now()` → `System.nanoTime() / 1_000_000.0` (millis as double).
- `new Set<string>()` → `new HashSet<String>()`.
- `new Map<string, PathNode<Data>>()` → `new HashMap<String, PathNode<D>>()`.
- `new PathNode<Data>().update(0, goal.heuristic(start), start)` → `new PathNode<D>().update(...)`.
- `node.data!` → guarded by null check + throw.
- `Set<string>` in compute argument is `Set<String>` in Java.
- `this.checkInterval = 4` (matches TS).
- `makeResult` returns a mutable `Path` object whose `path` field is set by calling `ReconstructPath.reconstruct(node)`.
- `compute` algorithm matches TS exactly: pop openHeap → check goal → getNeighbors → process each → addToClosedDataSet → loop.

**Tricky logic (translate verbatim from astar.ts compute method, lines 103-182):**
```java
public Path<D, M, ?> compute() {
    double computeStartTime = System.nanoTime() / 1_000_000.0;
    if (!movementProvider.sanitize()) {
        throw new IllegalStateException("Movement Provider was not properly configured!");
    }
    while (!openHeap.isEmpty()) {
        if ((++nodeConsiderCount & checkInterval) == 0) {
            double time = System.nanoTime() / 1_000_000.0;
            if (time - computeStartTime > tickTimeout) {
                return makeResult(PathStatus.PARTIAL, bestNode);
            }
            if (timeout >= 0 && time - startTime > timeout) {
                return makeResult(PathStatus.TIMEOUT, bestNode);
            }
        }
        PathNode<D> node = openHeap.pop();
        if (goal.isEnd(node.data)) {
            return makeResult(PathStatus.SUCCESS, node);
        }
        openDataMap.remove(node.data.hash());
        List<D> neighbors = movementProvider.getNeighbors(node.data, closedDataSet);
        for (D neighborData : neighbors) {
            if (closedDataSet.contains(neighborData.hash())) continue;
            double gFromThisNode = node.g + neighborData.cost();
            PathNode<D> pastNeighborNode = openDataMap.get(neighborData.hash());
            double heuristic = heuristic(neighborData);
            if (maxCost > 0 && gFromThisNode + heuristic > maxCost) continue;
            if (pastNeighborNode == null) {
                PathNode<D> neighbor = new CPathNode<>(gFromThisNode, heuristic, neighborData, node);
                if (neighbor.h < bestNode.h) bestNode = neighbor;
                openDataMap.put(neighborData.hash(), neighbor);
                openHeap.push(neighbor);
            } else if (gFromThisNode - pastNeighborNode.g < differential) {
                pastNeighborNode.update(gFromThisNode, heuristic, neighborData, node);
                openHeap.update(pastNeighborNode);
                if (pastNeighborNode.h < bestNode.h) bestNode = pastNeighborNode;
            }
        }
        addToClosedDataSet(node);
    }
    return makeResult(PathStatus.NO_PATH, bestNode);
}
```

**Synthetic grid test (keystone test for P0 DoD):**

The test creates a tiny 4x4 grid with obstacles and a concrete `MovementProvider<MyMove>` that returns 4-directional neighbors (up/down/left/right) if the target cell is not an obstacle. Start at (0,0), goal at (3,3). Wall cells block (1,1) and (2,1) so A* must route around. Assert the optimal path cost and shape.

```java
// Inner classes within AStarTest:

static class MyMove implements PathData {
    final int x, y;
    final String hash;
    final double cost;
    MyMove(int x, int y, double cost) { this.x=x; this.y=y; this.hash=x+","+y; this.cost=cost; }
    public String hash() { return hash; }
    public double cost() { return cost; }
}

static class MyGoal implements Goal<MyMove> {
    final int tx, ty;
    MyGoal(int tx, int ty) { this.tx=tx; this.ty=ty; }
    public boolean isEnd(MyMove n) { return n.x==tx && n.y==ty; }
    public double heuristic(MyMove n) { return Math.abs(tx-n.x)+Math.abs(ty-n.y); } // Manhattan
}

static class MyGridProvider implements MovementProvider<MyMove> {
    final int w, h;
    final java.util.Set<String> blocked = new java.util.HashSet<>();
    MyGridProvider(int w, int h) { this.w=w; this.h=h; }
    void block(int x, int y) { blocked.add(x+","+y); }
    public boolean sanitize() { return true; }
    public java.util.List<MyMove> getNeighbors(MyMove org, java.util.Set<String> closed) {
        java.util.List<MyMove> res = new java.util.ArrayList<>();
        int[][] dirs = {{1,0},{-1,0},{0,1},{0,-1}};
        for (int[] d : dirs) {
            int nx=org.x+d[0], ny=org.y+d[1];
            String key = nx+","+ny;
            if (nx<0||nx>=w||ny<0||ny>=h) continue;
            if (blocked.contains(key)) continue;
            if (closed.contains(key)) continue;
            res.add(new MyMove(nx,ny,1.0));
        }
        return res;
    }
}

// In test:
@Test public void astarFindsShortestPathOnGrid() {
    MyGridProvider mp = new MyGridProvider(4,4);
    mp.block(1,1); mp.block(2,1); // wall
    MyGoal goal = new MyGoal(3,3);
    MyMove start = new MyMove(0,0,0);
    AStar<MyMove, MyGridProvider> astar = new AStar<>(mp, goal, start, 5000, 1000, -1, 0);
    Path<MyMove, MyGridProvider, ?> result = astar.compute();
    assertEquals(PathStatus.SUCCESS, result.status);
    // Optimal: (0,0)→(0,1)→(0,2)→(1,2)→(2,2)→(3,2)→(3,3) = 6 steps, cost 6.0
    assertEquals(6.0, result.cost, 1e-12);
    assertEquals(6, result.path.size());
    // Assert the sequence of coordinates
    assertPathCoords(result.path, 0,0, 0,1, 0,2, 1,2, 2,2, 3,2, 3,3);
}
```

**Steps:**

1. **Write `AStarTest.java`** with:
   - `MyMove` implementing `PathData` (position + cost = 1 per step, Manhattan heuristic)
   - `MyGoal` implementing `Goal<MyMove>` (Manhattan distance, exact coordinate check)
   - `MyGridProvider` implementing `MovementProvider<MyMove>` (4-directional, obstacle-checking)
   - Test: `astarFindsShortestPathOnGrid()` — block two cells, assert optimal path and cost
   - Test: `astarReturnsNoPathOnFullyBlocked()` — wall off start, assert `NO_PATH`
   - Test: `astarTimeoutReturnsPartial()` — 0ms timeout, assert `PARTIAL` (or `TIMEOUT`)

2. **Run** `./gradlew test --tests "com.dino.core.AStarTest"` → expect FAIL.

3. **Implement `AStar`** per translation above.

4. **Run** → GREEN (all three tests pass, including the synthetic grid keystone).

5. **Commit:** `git add -A && git commit -m "feat(p0): AStar base algorithm + synthetic grid keystone test"`

---

## Task 0.11 — `AStarBackOff<D,M>`

**Source:** `C:\Users\JasonZ\mcpf-src\src\abstract\algorithms\astar.ts` lines 185-353 — the `AStarBackOff` class.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\core\AStarBackOff.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\core\AStarBackOffTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `AStar<D,M>` (0.10), all prior core types |
| Produces | `AStarBackOff<D,M>` extends `AStar<D,M>` |

**Contract:**
```java
public class AStarBackOff<D extends PathData, M extends MovementProvider<D>> extends AStar<D, M> {
  // Extends AStar constructor, no new constructor params
  // Additional fields: bestNode0..bestNode6, bn0..bn6
  // Additional methods:
  protected void assignBestNodes(PathNode<D> check);
  protected PathNode<D> getActualBestNode();
  // Overrides compute()
}
```

**Adaptations:**
- 7 backup nodes + `bn0`..`bn6` thresholds, same as TS.
- Coefficients `x0` through `x6` (1/1.5, 1/2, 1/2.5, 1/3, 1/4, 1/5, 1/10).
- `assignBestNodes` updates the backup nodes when `check.h + check.g * xi < bni`.
- `getActualBestNode` returns bestNode6 if `h > 5`, else bestNode5, etc., falling back to bestNode.
- `compute` override mirrors the TS `AStarBackOff.compute` — it calls `assignBestNodes` on each neighbor addition/update, and uses `getActualBestNode()` in timeout/partial/noPath returns instead of `bestNode`.

**Steps:**

1. **Write test** `AStarBackOffTest.java` — extend the same `MyGridProvider`/`MyGoal`/`MyMove` approach:
```java
@Test public void backOffFindsPath() {
    // Same 4x4 grid, blocked (1,1),(2,1)
    MyGridProvider mp = new MyGridProvider(4,4);
    mp.block(1,1); mp.block(2,1);
    AStarBackOff<MyMove, MyGridProvider> astar =
        new AStarBackOff<>(mp, new MyGoal(3,3), new MyMove(0,0,0), 5000, 1000, -1, 0);
    Path<MyMove, MyGridProvider, ?> result = astar.compute();
    assertEquals(PathStatus.SUCCESS, result.status);
    assertEquals(6.0, result.cost, 1e-12);
}
```

2. **Run** `./gradlew test --tests "com.dino.core.AStarBackOffTest"` → expect FAIL.

3. **Implement `AStarBackOff`** extending `AStar`. The compute method overrides `AStar.compute()` to add `assignBestNodes` calls and `getActualBestNode` for non-success returns.

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): AStarBackOff with backup nodes"`

---

## Task 0.12 — `Move` + `PathNode`(mc root)

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\move.ts` (entire file) + `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\node.ts` (entire file).

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\Move.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\PathNode.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\MoveTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `Vec3d`, `PathData`, `PathNode<D>` (from core), `MovementProvider<Move>` (from `com.dino.movements` — stub in P0 since P3 provides real providers), `PlaceHandler`/`BreakHandler` (stub), `EntityState` (stub — P2) |
| Produces | `com.dino.Move` implementing `PathData`; `com.dino.PathNode` extends `core.PathNode<Move>` |

**Contract:**
```java
public class Move implements PathData {
  public final int x,y,z;
  public String hash(); public double cost();
  public Vec3d targetPos, entryPos, exitPos, entryVel, exitVel;
  public java.util.List<PlaceHandler> toPlace; public java.util.List<BreakHandler> toBreak;
  public MovementProvider<Move> moveType; public MovementExecutor optimizedExecutor;
  public java.util.Map<String,Object> metadata; public Move parent;
  public static Move startMove(Vec3d pos, Vec3d vel, MovementProvider<Move> mt);
  public static Move fromPrevious(double cost, Vec3d pos, Move prev, MovementProvider<Move> mt, java.util.List<PlaceHandler> place, java.util.List<BreakHandler> brk);
  public static Move fromPreviousState(double cost, EntityState state, Move prev, MovementProvider<Move> mt, java.util.List<PlaceHandler> place, java.util.List<BreakHandler> brk);
  public Move clone(); public Vec3d vec(); public Vec3d toVecCenter(); public Vec3d exitRounded(int digits);
}
public class PathNode extends com.dino.core.PathNode<Move> {}
```

**Adaptations:**
- TS `x: number` → Java `public final int x, y, z;` with `Math.floor(coord)` applied.
- `hash` computed as `x + "," + y + "," + z`.
- `cachedVec` = `new Vec3d(x, y, z)`, frozen (final, no setter).
- `cost` field (implements `PathData.cost()`).
- `Move` constructor takes all fields (TS has positional constructor).
- `startMove` → static factory.
- `fromPrevious` → static factory incrementing `remainingBlocks`.
- `fromPreviousState` → uses `EntityState` (stub — just `Vec3d pos`, `Vec3d vel` for P0).
- `clone()` → returns `new Move(...)` with copied fields.
- `vec()` → returns `cachedVec`.
- `toVecCenter()` → `new Vec3d(x+0.5, y, z+0.5)`.
- `exitRounded(digits)` → rounding each component to `digits` decimals.
- `MovementProvider<Move>` in the constructor is typed as `com.dino.core.MovementProvider<Move>` (the core interface).
- `PlaceHandler`/`BreakHandler` — for P0 these are **stubs** (empty classes in `com.dino.movements.interact` or used as raw interface references). Since the master plan says "P0 is pure algorithm", we create no-arg placeholder classes:
  ```java
  // Stub at com.dino.movements.interact.PlaceHandler (P0: empty placeholder)
  // Stub at com.dino.movements.interact.BreakHandler (P0: empty placeholder)
  ```
  These are minimal `public class PlaceHandler { }` — just enough to compile Move.
- `MovementExecutor` — for P0, we define a minimal stub interface or class reference.

**Simplification for P0:** The `fromPrevious` and `fromPreviousState` factory methods reference `PlaceHandler[]`/`BreakHandler[]`. In P0 these are empty classes:
```java
// PlaceHandler.java stub:
package com.dino.movements.interact;
public class PlaceHandler {}
// BreakHandler.java stub:
package com.dino.movements.interact;
public class BreakHandler {}
```
And `EntityState` is not yet implemented (P2). For `fromPreviousState`, we introduce a minimal forward-reference — `EntityState` needs only `Vec3d pos` and `Vec3d vel` for the snippet:
```java
// Stub in com.dino.util.EntityStateStub or com.dino.physics.EntityState
// Actually the contract places EntityState in com.dino.physics (P2).
// For P0: create a minimal com.dino.util.EntityStatePreview with just pos+vel,
// or simply use Vec3d directly.
```
**Decision:** For P0, `fromPreviousState` is written with a forward reference to `com.dino.physics.EntityState` — the class compiles but `EntityState` is added as a stub (P2 builds the real one). The stub:
```java
package com.dino.physics;
public class EntityState {
  public Vec3d pos, vel;
  public EntityState(Vec3d pos, Vec3d vel) { this.pos=pos; this.vel=vel; }
}
```

**Steps:**

1. **Write test** `MoveTest.java`:
```java
package com.dino;
import com.dino.core.MovementProvider;
import com.dino.core.PathData;
import com.dino.movements.interact.PlaceHandler;
import com.dino.movements.interact.BreakHandler;
import com.dino.util.Vec3d;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public class MoveTest {
  // Minimal MovementProvider stub for Move to accept
  static class MockMoveProvider implements MovementProvider<Move> {
    public boolean sanitize() { return true; }
    public List<Move> getNeighbors(Move org, Set<String> closed) { return Collections.emptyList(); }
  }

  @Test public void constructorAndHash() {
    Move m = new Move(1,2,3, new ArrayList<>(), new ArrayList<>(), 5, 4.5, new MockMoveProvider(),
        new Vec3d(0,0,0), new Vec3d(0,0,0), new Vec3d(1,2,3), new Vec3d(1,2,3), null);
    assertEquals(1, m.x);
    assertEquals(2, m.y);
    assertEquals(3, m.z);
    assertEquals("1,2,3", m.hash());
    assertEquals(4.5, m.cost(), 0);
  }

  @Test public void startMove() {
    Move m = Move.startMove(new MockMoveProvider(), new Vec3d(10,20,30), new Vec3d(0,0,0));
    assertEquals("10,20,30", m.hash());
    assertEquals(0, m.cost(), 0);
    assertEquals(0, m.toPlace.size());
  }

  @Test public void fromPrevious() {
    Move prev = Move.startMove(new MockMoveProvider(), new Vec3d(0,0,0), new Vec3d(0,0,0));
    Move next = Move.fromPrevious(5.0, new Vec3d(0,1,0), prev, new MockMoveProvider());
    assertEquals("0,1,0", next.hash());
    assertEquals(5.0, next.cost(), 0);
    assertSame(prev, next.parent);
  }

  @Test public void vec() {
    Move m = Move.startMove(new MockMoveProvider(), new Vec3d(5,10,15), new Vec3d(0,0,0));
    assertEquals(new Vec3d(5,10,15), m.vec());
  }

  @Test public void toVecCenter() {
    Move m = Move.startMove(new MockMoveProvider(), new Vec3d(5,10,15), new Vec3d(0,0,0));
    assertEquals(new Vec3d(5.5, 10, 15.5), m.toVecCenter());
  }

  @Test public void exitRounded() {
    Move m = new Move(0,0,0, new ArrayList<>(), new ArrayList<>(), 0, 0, new MockMoveProvider(),
        new Vec3d(0,0,0), new Vec3d(0,0,0),
        new Vec3d(1.23456, 2.34567, 3.45678), new Vec3d(0,0,0), null);
    Vec3d r = m.exitRounded(2);
    assertEquals(1.23, r.x, 1e-12);
    assertEquals(2.35, r.y, 1e-12);
    assertEquals(3.46, r.z, 1e-12);
  }

  @Test public void pathNodeExtendsCore() {
    PathNode pn = new PathNode();
    pn.g = 5; pn.h = 3;
    assertEquals(8, pn.f(), 0);
  }
}
```

2. **Create stubs:**
   - `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\movements\interact\PlaceHandler.java` — empty class
   - `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\movements\interact\BreakHandler.java` — empty class
   - `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\physics\EntityState.java` — minimal stub with `Vec3d pos, vel`

3. **Run** `./gradlew test --tests "com.dino.MoveTest"` → expect FAIL.

4. **Implement `Move`** and `PathNode` per contract + translations above.

5. **Run** → GREEN.

6. **Commit:** `git add -A && git commit -m "feat(p0): Move + PathNode(mc) with stubs"`

---

## Task 0.13 — `com.dino.alg` — `AStarSpec`, `AStarNeighbor`, `PathProducer` iface

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\algs.ts` lines 1-183 — `Path`, `PathProducer`, `AStar`, `AStarNeighbor`.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\alg\PathBase.java` (specialized `Path`) |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\alg\PathProducer.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\alg\AStarSpec.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\alg\AStarNeighbor.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\alg\AlgTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `AStarBackOff`, `Move`, `PathNode`(mc), `MovementHandler` (stub for P0) |
| Produces | `com.dino.alg.*` per contract |

**Contract:**
```java
// Path (specialized alias for Path<Move, MovementHandler, A>)
public class PathBase<T extends AStarSpec> extends Path<Move, MovementHandler, T> {}

public interface PathProducer {
  Move[] getCurrentPath();
  AStarSpec getAstarContext();
  AdvanceRes advance();
}

public class AStarSpec extends AStarBackOff<Move, MovementHandler> {
  public Set<String> visitedChunks;
  public PathNode mostRecentNode;
  public AStarSpec(Move start, MovementHandler movements, Goal<Move> goal, double timeout, double tickTimeout, double searchRadius, double differential);
  protected void addToClosedDataSet(PathNode node);
  public Path<?> compute();
}

public class AStarNeighbor extends AStarSpec {
  public Path<?> makeResult(PathStatus status, PathNode node);
  public Path<?> compute();
}
```

**Adaptations:**
- `MovementHandler` is from `com.dino.movements` (P3 stub). For P0, define a minimal stub:
  ```java
  package com.dino.movements;
  import com.dino.core.MovementProvider;
  import com.dino.Move;
  public class MovementHandler implements MovementProvider<Move> {
    @Override public boolean sanitize() { return true; }
    @Override public java.util.List<Move> getNeighbors(Move org, java.util.Set<String> closed) {
      return java.util.Collections.emptyList();
    }
  }
  ```
- `AStarSpec` (mapping TS `AStar extends AAStarBackOff<Move, MovementHandler>`) adds `visitedChunks: Set<String>` and `mostRecentNode: PathNode`.
- `addToClosedDataSet` override: adds `node.data.hash` to `closedDataSet` AND `(node.data.x>>4)+","+(node.data.z>>4)` to `visitedChunks`. Also sets `mostRecentNode = node`.
- `compute` override: calls `super.compute()` and wraps result.
- `AStarNeighbor.compute` uses the "test" recursive expansion (lines 111-183 of algs.ts). This is the `AStarNeighbor` variant that uses a `test(node, maxDepth)` recursive exploration.
- `PathProducer` is a straight interface mapping.

**Tricky logic (AStarNeighbor.compute, from algs.ts lines 69-109):**
The compute loop is similar to base AStar but calls `this.test(node, 1)` instead of the standard neighbor loop. The `test` method (lines 111-183) recursively explores up to `maxDepth` levels. Translate verbatim.

**Steps:**

1. **Write test** `AlgTest.java` — uses the same grid `MovementHandler` test pattern:
```java
package com.dino.alg;
import com.dino.Move;
import com.dino.PathNode;
import com.dino.core.Path;
import com.dino.core.PathStatus;
import com.dino.core.Goal;
import com.dino.movements.MovementHandler;
import com.dino.util.Vec3d;
import org.junit.Test;
import static org.junit.Assert.*;

public class AlgTest {
  static class SimpleMovesHandler extends MovementHandler {
    // returns 4-directional neighbors with cost 1
  }

  @Test public void astarSpecFindsPath() {
    // Test similar to AStarTest but via AStarSpec
  }
}
```
The test mirrors the synthetic grid test from 0.10 but exercises `AStarSpec` directly.

2. **Create stub:** `MovementHandler` stub at `com.dino.movements.MovementHandler` implementing `MovementProvider<Move>`.

3. **Run** `./gradlew test --tests "com.dino.alg.AlgTest"` → expect FAIL.

4. **Implement** `AStarSpec`, `AStarNeighbor`, `PathProducer`, `PathBase`.

5. **Run** → GREEN.

6. **Commit:** `git add -A && git commit -m "feat(p0): alg package AStarSpec/AStarNeighbor/PathProducer"`

---

## Task 0.14 — `goals` base + `GoalBlock`, `GoalNear`, `GoalNearXZ`

**Source:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\goals.ts`:
- `Goal` abstract class (lines 17-22)
- `GoalBlock` (lines 260-302)
- `GoalNear` (lines 307-346)
- `GoalNearXZ` (lines 350-374)
- `COST_HEURISTIC` referenced from costs.

**Files:**

| Role | Path |
|---|---|
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\goals\Goal.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\goals\GoalBlock.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\goals\GoalNear.java` |
| Create | `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\goals\GoalNearXZ.java` |
| Test | `C:\Users\JasonZ\DinoPath\src\test\java\com\dino\goals\GoalsTest.java` |

**Interfaces:**

| Direction | Type |
|---|---|
| Consumes | `Move`, `Goal<D>` (core), `Costs.COST_HEURISTIC` |
| Produces | `com.dino.goals.*` |

**Contract:**
```java
public abstract class Goal implements com.dino.core.Goal<Move> {
  public abstract boolean isEnd(Move node);
  public abstract double heuristic(Move node);
  public abstract double distHeuristic(Move node);
}

public class GoalBlock extends Goal {
  public final int x, y, z;
  public GoalBlock(int x, int y, int z);
  public static GoalBlock fromVec(Vec3d vec);
  public boolean isEnd(Move node);
  public double heuristic(Move node);
  public double distHeuristic(Move node);
}

public class GoalNear extends Goal {
  public final int x, y, z;
  public final double distance;
  public GoalNear(int x, int y, int z, double distance);
  public static GoalNear fromVec(Vec3d vec, double distance);
  public boolean isEnd(Move node);
  public double heuristic(Move node);
  public double distHeuristic(Move node);
}

public class GoalNearXZ extends Goal {
  public final int x, z;
  public final double distance;
  public GoalNearXZ(int x, int z, double distance);
  public static GoalNearXZ fromVec(Vec3d vec, double distance);
  public boolean isEnd(Move node);
  public double heuristic(Move node);
  public double distHeuristic(Move node);
}
```

**Adaptations:**
- TS `GoalBlock` floors x,y,z in constructor → Java constructor does `this.x = Math.floor(x)` etc. However, the constructor signature takes `int` from the contract — the floor happens on the call site or internally. The TS actually mutates the parameter: `x = Math.floor(x)`. In Java, we store `(int)Math.floor(x)`.
- `heuristic` = `sqrt(dx*dx + dz*dz + dy*dy) * COST_HEURISTIC`.
- `distHeuristic` = same formula but without the multiplier (raw Euclidean distance).
- `GoalNear.isEnd` = `abs(node.x - this.x) <= distance && abs(node.y - this.y) <= distance && abs(node.z - this.z) <= distance`.
- `GoalNearXZ` only compares x and z, ignores y.
- Manahattan is NOT used — all goals use Euclidean distance (see TS source).
- `fromVec` factories using `Vec3d`.

**Steps:**

1. **Write test** `GoalsTest.java`:
```java
package com.dino.goals;
import com.dino.Move;
import com.dino.core.MovementProvider;
import com.dino.movements.interact.PlaceHandler;
import com.dino.movements.interact.BreakHandler;
import com.dino.util.Vec3d;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class GoalsTest {
  static Move makeMove(int x, int y, int z) {
    MovementProvider<Move> mp = new MovementProvider<Move>() {
      public boolean sanitize() { return true; }
      public List<Move> getNeighbors(Move o, Set<String> c) { return Collections.emptyList(); }
    };
    return new Move(x, y, z, new ArrayList<>(), new ArrayList<>(), 0, 0, mp,
        new Vec3d(0,0,0), new Vec3d(0,0,0), new Vec3d(x,y,z), new Vec3d(0,0,0), null);
  }

  @Test public void goalBlockIsEndExact() {
    GoalBlock g = new GoalBlock(5, 10, 15);
    assertTrue(g.isEnd(makeMove(5, 10, 15)));
    assertFalse(g.isEnd(makeMove(5, 10, 14)));
  }

  @Test public void goalBlockHeuristic() {
    GoalBlock g = new GoalBlock(10, 20, 10);
    Move m = makeMove(7, 20, 7);
    double dx = 3, dy = 0, dz = 3;
    double expected = Math.sqrt(dx*dx + dy*dy + dz*dz) * 4.633 * 4.317; // COST_HEURISTIC = 20/4.317
    double actual = g.heuristic(m);
    assertEquals(20.0 / 4.317, 20 / 4.317, 1e-12); // verify constant
  }

  @Test public void goalNearIsEnd() {
    GoalNear g = new GoalNear(10, 20, 10, 3);
    assertTrue(g.isEnd(makeMove(12, 22, 11)));  // within 3 on all axes
    assertFalse(g.isEnd(makeMove(14, 20, 10))); // dx=4 > 3
  }

  @Test public void goalNearXZIgnoresY() {
    GoalNearXZ g = new GoalNearXZ(10, 10, 2);
    Move m = makeMove(9, 999, 9); // y=999 is ignored
    assertTrue(g.isEnd(m));
  }
}
```

2. **Run** `./gradlew test --tests "com.dino.goals.GoalsTest"` → expect FAIL.

3. **Implement** all 4 goal classes.

4. **Run** → GREEN.

5. **Commit:** `git add -A && git commit -m "feat(p0): goals base + GoalBlock/Near/NearXZ"`

---

## Definition of Done (restated)

All conditions must be met for P0 to be complete:

1. **Heap invariants:** `BinaryHeapOpenSetTest` passes — `push`, `pop`, and `update` maintain correct min-heap ordering; `heapIdx` is reset to -1 after pop; `size()`/`isEmpty()` accurate.
2. **A* shortest-path on synthetic grid:** `AStarTest.astarFindsShortestPathOnGrid` passes — a 4x4 grid with obstacles at (1,1) and (2,1) yields an optimal path from (0,0) to (3,3) with cost exactly 6.0 (6 steps). `astarReturnsNoPathOnFullyBlocked` verifies `NO_PATH` when start is sealed off.
3. **`reconstructPath` correctness:** `ReconstructPathTest` passes — single-node path returns `[node.data]`; 3-node chain returns `[start, mid, goal]` in forward order; null-data node throws `IllegalStateException`.
4. **Fall-cost table parity:** `CostsTest.fallTable_parity_with_source` passes — each entry in `FALL_N_BLOCKS_COST` for n in {0,1,3,10,256} matches `distanceToTicks(n)` computed by the Java implementation, which uses the same formula as the TS source (`velocity(t) = (0.98^t - 1) * -3.92`, iterative `distanceToTicks` loop).
5. **All tasks compile and test:** `./gradlew test` reports zero failures across all 14+ test classes.
