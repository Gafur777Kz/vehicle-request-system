package kz.narxoz.vrs.domain;

// сосед сейчас недоступен: таймаут, соединение не открылось, 429 или 5xx. "Попробуйте позже"
public class DownstreamUnavailable extends RuntimeException {

    public DownstreamUnavailable(String message) {
        super(message);
    }
}
