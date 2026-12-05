package info.dspin.app

/**
 * Заметка для разработчика (сами тесты гоняются отдельной JVM-программой).
 *
 * - Диаризация: параметры подобраны на синтетических голосах в app/src/test/resources/voices,
 *   проверка — _test/kt/Check.kt (A↔повтор A = 0.07, A↔B = 1.52, порог 0.45).
 * - Расписание: _test/sched (13 проверок, все проходят).
 * - Разбор поисковых запросов: _test/search (даты, интервалы, слова).
 *
 * Android unit-тесты в этом окружении не запускаются (ClassNotFoundException в Gradle Test Executor),
 * поэтому проверки выполняются отдельными JVM-программами.
 */
internal object DiarizationNotes
