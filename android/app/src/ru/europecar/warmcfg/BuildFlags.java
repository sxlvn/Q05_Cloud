package ru.q05cloud.app;

/**
 * Флаги сборки. На время разработки RELEASE=false: служебные команды доступны.
 * Перед публикацией поставить RELEASE=true и пересобрать.
 */
final class BuildFlags {

    private BuildFlags() { }

    /** true = публичная сборка: служебные команды выключены. */
    static final boolean RELEASE = false;
}
