package kz.narxoz.vrs.domain;

// сосед ответил, что мы прислали плохой запрос: 4xx, кроме 429
public class DownstreamRejected extends RuntimeException {

    public DownstreamRejected(String message) {
        super(message);
    }
}
