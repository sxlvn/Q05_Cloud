package ru.europecar.warmcfg.ota;

/** Ошибка проверки обновления. Сообщения попадают в журнал, без секретов. */
public final class OtaException extends Exception {
    public OtaException(String message) { super(message); }
}
