package app.charlist.platform

import app.charlist.db.CharListDatabase
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.util.Properties

fun openDesktopDatabase(file: File): JdbcSqliteDriver {
    file.parentFile?.mkdirs()
    return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), CharListDatabase.Schema).also {
        it.execute(null, "PRAGMA foreign_keys=ON", 0)
        it.execute(null, "PRAGMA busy_timeout=5000", 0)
        it.execute(null, "PRAGMA journal_mode=WAL", 0)
    }
}
