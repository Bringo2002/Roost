package com.roost.service;

import com.roost.repository.PropertyRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.stream.LongStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PhotoThumbnailBackfillTaskTest {

    private static final int BATCH = 2;

    @Mock private PropertyRepository repository;
    @Mock private PhotoThumbnailService thumbnails;

    private PhotoThumbnailBackfillTask task(boolean enabled) {
        return new PhotoThumbnailBackfillTask(repository, thumbnails, enabled, BATCH);
    }

    /**
     * Stores listings 1..n, listing k holding the photos named by {@code photosOf}.
     * Serves them the way the keyset query does: ids after the cursor, in order, one page at a time.
     */
    private void storeHolds(int listings, java.util.function.IntFunction<List<String>> photosOf) {
        when(repository.findIdsAfter(anyLong(), any(Pageable.class))).thenAnswer(inv -> {
            long after = inv.getArgument(0);
            Pageable page = inv.getArgument(1);
            return LongStream.rangeClosed(1, listings).filter(id -> id > after).limit(page.getPageSize()).boxed().toList();
        });
        when(repository.findCoverPhotoUrls(any())).thenReturn(List.of());
        when(repository.findGalleryPhotoUrls(any())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            return ids.stream().flatMap(id -> photosOf.apply(id.intValue()).stream()).toList();
        });
    }

    @Test
    @DisplayName("it works through every listing's photos once, in batches, then stops")
    void walksEverythingOnceThenStops() {
        storeHolds(5, id -> List.of("p" + id + "a", "p" + id + "b"));
        PhotoThumbnailBackfillTask task = task(true);

        for (int run = 0; run < 8; run++) {
            task.run();
        }

        for (int id = 1; id <= 5; id++) {
            verify(thumbnails, times(1)).generateIfMissing("p" + id + "a");
            verify(thumbnails, times(1)).generateIfMissing("p" + id + "b");
        }
        verify(thumbnails, times(10)).generateIfMissing(anyString());
    }

    @Test
    @DisplayName("a photo shared by listings in one batch is handled once")
    void sharedPhotoIsHandledOnce() {
        storeHolds(2, id -> List.of("shared.jpg"));

        task(true).run();

        verify(thumbnails, times(1)).generateIfMissing("shared.jpg");
    }

    @Test
    @DisplayName("when switched off it does nothing")
    void disabledDoesNothing() {
        task(false).run();

        verifyNoInteractions(repository, thumbnails);
    }

    @Test
    @DisplayName("a photo that fails does not stop the rest of its batch or the walk")
    void oneFailureDoesNotStall() {
        storeHolds(4, id -> List.of("p" + id));
        when(thumbnails.generateIfMissing("p1")).thenThrow(new RuntimeException("could not read"));
        PhotoThumbnailBackfillTask task = task(true);

        task.run();
        task.run();

        verify(thumbnails, times(1)).generateIfMissing("p1");
        verify(thumbnails, times(1)).generateIfMissing("p2");
        verify(thumbnails, times(1)).generateIfMissing("p3");
        verify(thumbnails, times(1)).generateIfMissing("p4");
    }

    @Test
    @DisplayName("a batch where every photo fails is tried again, since storage is probably down")
    void wholeBatchFailingIsRetried() {
        storeHolds(4, id -> List.of("p" + id));
        when(thumbnails.generateIfMissing(anyString())).thenThrow(new RuntimeException("storage down"));
        PhotoThumbnailBackfillTask task = task(true);

        task.run();
        task.run();

        verify(thumbnails, times(2)).generateIfMissing("p1");
        verify(thumbnails, never()).generateIfMissing("p3");
    }

    @Test
    @DisplayName("a batch that keeps failing is moved past after a few tries")
    void stuckBatchIsMovedPast() {
        storeHolds(4, id -> List.of("p" + id));
        when(thumbnails.generateIfMissing("p1")).thenThrow(new RuntimeException("never works"));
        when(thumbnails.generateIfMissing("p2")).thenThrow(new RuntimeException("never works"));
        PhotoThumbnailBackfillTask task = task(true);

        for (int run = 0; run < PhotoThumbnailBackfillTask.MAX_STALLED_RUNS + 1; run++) {
            task.run();
        }

        verify(thumbnails, times(PhotoThumbnailBackfillTask.MAX_STALLED_RUNS)).generateIfMissing("p1");
        verify(thumbnails, times(1)).generateIfMissing("p3");
    }
}
