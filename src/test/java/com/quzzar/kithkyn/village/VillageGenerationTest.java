package com.quzzar.kithkyn.village;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class VillageGenerationTest {
    @Test
    void candidatesAreStableUniqueBoundedAndNearestFirstInNegativeRegions() {
        for (int x : List.of(-30, -1, 0, 20)) {
            ChunkPos anchor = VillageGeneration.villageChunk(73L, x, -2);
            List<BlockPos> sites = VillageGeneration.candidateSites(73L, x, -2);
            assertEquals(sites, VillageGeneration.candidateSites(73L, x, -2));
            assertEquals(25, sites.size());
            assertEquals(25, new HashSet<>(sites).size());
            assertEquals(anchor.getMiddleBlockPosition(0), sites.getFirst());
            double previous = -1;
            for (BlockPos site : sites) {
                assertTrue(Math.abs(site.getX() - sites.getFirst().getX()) <= 64);
                assertTrue(Math.abs(site.getZ() - sites.getFirst().getZ()) <= 64);
                double distance = site.distSqr(sites.getFirst());
                assertTrue(distance >= previous);
                previous = distance;
            }
            assertEquals(x, Math.floorDiv(anchor.x, 34));
            assertEquals(-2, Math.floorDiv(anchor.z, 34));
        }
    }

    @Test
    void rejectedAnchorFallsBackAndDeferredSitesAreNotExhausted() {
        List<BlockPos> sites = VillageGeneration.candidateSites(1L, 0, 0);
        var search = new VillageGeneration.Search(sites);
        assertEquals(sites.getFirst(), search.next());
        search.reject(sites.getFirst());
        for (int i = 1; i < sites.size(); i++) assertEquals(sites.get(i), search.next());
        assertEquals(sites.get(1), search.next(), "Unloaded/deferred sites must remain eligible");
        sites.forEach(search::reject);
        assertNull(search.next(), "Finite rejection set must stop the search");
    }

    @Test
    void reservationBlocksAnotherProbeAndFailedCallbackResumesWithoutRerolling() {
        List<BlockPos> sites = VillageGeneration.candidateSites(1L, 0, 0);
        var search = new VillageGeneration.Search(sites);
        search.next();
        search.reserve();
        assertNull(search.next());
        search.complete(false);
        assertEquals(sites.get(1), search.next());
        search.reserve();
        search.complete(true);
        assertNull(search.next());
    }

    @Test
    void separationIsHorizontalAndBoundaryIsInclusive() {
        assertTrue(VillageGeneration.tooClose(new BlockPos(-100, -64, 10), new BlockPos(-100, 319, 10)));
        assertTrue(VillageGeneration.tooClose(BlockPos.ZERO, new BlockPos(271, 300, 0)));
        assertFalse(VillageGeneration.tooClose(BlockPos.ZERO, new BlockPos(272, 0, 0)));
        assertFalse(VillageGeneration.tooClose(BlockPos.ZERO, new BlockPos(200, 0, 200)));
    }

    @Test
    void pruneSearchesCapsCacheInLeastRecentlyUsedOrder() {
        var generation = new VillageGeneration();
        int total = VillageGeneration.MAX_CACHED_SEARCHES + 10;
        for (int i = 0; i < total; i++) {
            generation.searchFor(73L, ChunkPos.asLong(i, 0));
        }
        // Touch region 0 so it becomes most-recently used and survives eviction.
        long refreshed = ChunkPos.asLong(0, 0);
        generation.searchFor(73L, refreshed);

        generation.pruneSearches(Set.of());

        assertEquals(VillageGeneration.MAX_CACHED_SEARCHES, generation.cachedSearchCount());
        assertTrue(generation.hasCachedSearch(refreshed), "Recently accessed region should survive LRU eviction");
        for (int i = 1; i <= 10; i++) {
            assertFalse(generation.hasCachedSearch(ChunkPos.asLong(i, 0)),
                "Oldest inactive region " + i + " should be evicted");
        }
        assertTrue(generation.hasCachedSearch(ChunkPos.asLong(total - 1, 0)));
    }

    @Test
    void pruneSearchesPreservesActiveAndPendingRegions() {
        var generation = new VillageGeneration();
        long pendingKey = ChunkPos.asLong(0, 0);
        long activeKey = ChunkPos.asLong(1, 0);
        VillageGeneration.Search pendingSearch = generation.searchFor(73L, pendingKey);
        pendingSearch.reserve();
        generation.searchFor(73L, activeKey);

        int total = VillageGeneration.MAX_CACHED_SEARCHES + 5;
        for (int i = 2; i < total; i++) {
            generation.searchFor(73L, ChunkPos.asLong(i, 0));
        }

        generation.pruneSearches(Set.of(activeKey));

        assertEquals(VillageGeneration.MAX_CACHED_SEARCHES, generation.cachedSearchCount());
        assertTrue(generation.hasCachedSearch(pendingKey), "In-flight pending search must not be evicted");
        assertTrue(generation.hasCachedSearch(activeKey), "Active observer region must not be evicted");
        assertFalse(generation.hasCachedSearch(ChunkPos.asLong(2, 0)), "Oldest inactive non-pending region should be evicted");

        // Once the async founding callback completes, the settled region becomes eligible for eviction.
        pendingSearch.complete(true);
        generation.searchFor(73L, ChunkPos.asLong(total, 0));
        generation.pruneSearches(Set.of(activeKey));
        assertFalse(generation.hasCachedSearch(pendingKey), "Completed inactive region should become evictable");
    }
}
