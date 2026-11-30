package io.github.lidtol.steambacklog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Lanza la misma tarea en varios hilos a la vez, para reproducir carreras entre peticiones. */
final class Concurrently {

    private Concurrently() {}

    /**
     * Ejecuta {@code task} en {@code threads} hilos que arrancan juntos (esperan a una señal común, para que de verdad
     * coincidan) y devuelve las excepciones que hayan lanzado; vacía si todos acabaron bien.
     */
    static List<Throwable> run(int threads, Callable<?> task) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        List<Throwable> errors = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return task.call();
                }));
            }
            go.countDown();
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    errors.add(e.getCause());
                }
            }
        }
        return errors;
    }
}
