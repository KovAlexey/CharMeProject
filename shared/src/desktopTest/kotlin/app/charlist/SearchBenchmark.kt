package app.charlist

import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.platform.openDesktopDatabase
import app.charlist.search.SearchRequest
import app.charlist.ui.FileAccess
import app.charlist.ui.LibraryController
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import java.util.Locale

/** Fixed offline workload. Reports timings, never asserts wall-clock performance in tests. */
object SearchBenchmark {
    @JvmStatic fun main(args: Array<String>) = runBlocking {
        val output = File(args.single()).also { it.mkdirs() }
        val directory = Files.createTempDirectory("charlist-search-benchmark").toFile()
        try {
            openDesktopDatabase(directory.resolve("library.db")).use { driver ->
                var sequence = 0
                val id = { "benchmark_${sequence++}" }
                val repository = LibraryRepository(CharListDatabase(driver), id)
                val preset = PresetDefinition("benchmark", name = "Поисковый стенд", sections = listOf(
                    SectionDefinition("entries", "Записи", listOf(FieldDefinition("entries", "Документы", FieldType.LIST, Widget.LIST)))
                ))
                repository.install(preset)
                val description = "Запись исследователя: осмотрены архив, мастерская и пристань. Проверены заметки и список снаряжения. ".repeat(40)
                repeat(100) { owner ->
                    repository.create(preset, "Персонаж ${owner.toString().padStart(3, '0')}", mapOf("entries" to FieldValue(entries =
                        (0 until 100).map { entry ->
                            val index = owner * 100 + entry
                            ListEntry("entry_${entry.toString().padStart(3, '0')}", "Документ $index",
                                description + if (index % 500 == 0) " Ёлка %_" else "")
                        })))
                }
                require(repository.database.libraryQueries.searchCandidates("%", null).executeAsList().size == 10_000)
                println("SEARCH_BENCHMARK_DATASET_READY: 10000 documents, ${description.length} characters per description")
                repeat(2) { repository.search(SearchRequest("документ")) }
                fun number(n: Double) = String.format(Locale.ROOT, "%.3f", n)
                val rows = listOf("документ" to 10_000, "архив мастерская" to 10_000, "елка" to 20, "%_" to 20, "нетсовпадений" to 0).map { (query, expected) ->
                    val timings = List(3) {
                        val start = System.nanoTime()
                        val result = repository.search(SearchRequest(query))
                        require(result.total == expected) { "Unexpected result count for $query: ${result.total}" }
                        (System.nanoTime() - start) / 1_000_000.0
                    }.sorted()
                    "| `$query` | $expected | ${number(timings[1])} | ${number(timings.first())}–${number(timings.last())} |"
                }
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val packages = PackageService(repository, JvmZipCodec, id)
                val controller = LibraryController(repository, packages, object : FileAccess {
                    override suspend fun open(): ByteArray? = null
                    override suspend fun save(suggestedName: String, bytes: ByteArray) = false
                }, id, RuleEngine({ 1 }, id), scope)
                val input = try {
                    List(200) { n ->
                        val start = System.nanoTime()
                        controller.updateQuery("быстрый ввод $n")
                        (System.nanoTime() - start) / 1_000_000.0
                    }.sorted()
                } finally { controller.closeSearch(); scope.cancel() }
                val report = """
                    # Поиск: фиксированная библиотека из 10 000 документов

                    Host: ${System.getProperty("os.name")} ${System.getProperty("os.version")}, ${System.getProperty("os.arch")}; Java ${System.getProperty("java.version")}; ${Runtime.getRuntime().availableProcessors()} logical processors.

                    CPU: ${System.getenv("PROCESSOR_IDENTIFIER").orEmpty()}.

                    Набор: 100 персонажей × 100 элементов списка; описание ${description.length} символов, кириллица, ё и буквальные %_. Временная файловая SQLite, обычный репозиторий, без дополнительных индексов. Два прогревочных запроса, три измерения каждого запроса; время включает SQL, декодирование, фильтрацию, сортировку и подготовку первой страницы.

                    | Запрос | Всего | Медиана, мс | Минимум–максимум, мс |
                    |---|---:|---:|---:|
                    ${rows.joinToString("\n                    ")}

                    Синхронный вызов updateQuery (200 быстрых изменений): медиана ${number(input[input.size / 2])} мс, максимум ${number(input.last())} мс. Это время обработки ввода контроллером, без задержки до кадра Compose. Поиск выполняется после debounce 200 мс вне потока ввода. Полная задержка «ввод → кадр» здесь не измерялась.

                    Повторение: `.\gradlew.bat :shared:benchmarkSearch --console=plain`. Результаты зависят от JVM, диска, прогрева и фоновой нагрузки; порог CI по времени не устанавливается.
                """.trimIndent() + "\n"
                output.resolve("search-benchmark.md").writeText(report)
                println(report)
            }
        } finally { directory.deleteRecursively() }
    }
}
