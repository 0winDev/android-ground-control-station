package com.owindev.gcs

import java.io.File
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import org.amshove.kluent.shouldContain
import org.amshove.kluent.shouldContainAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.w3c.dom.Document
import org.w3c.dom.Element

/** The backup rules the manifest points to, read from `src/main/res/xml` (S-4). */
class BackupRulesTest {

    private lateinit var builder: DocumentBuilder

    @BeforeEach
    fun setUp() {
        builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
    }

    @Tag("REQ-049")
    @Test
    fun `GIVEN the rules for Android 11 and lower WHEN reading what backup excludes THEN the flight logs are`() {
        val rules = builder.parse(File(RULES_FOLDER, "backup_rules.xml"))

        val result = rules.excluded("full-backup-content", FILES_DOMAIN)

        result shouldContain RECORDINGS_FOLDER
    }

    @Tag("REQ-049")
    @Test
    fun `GIVEN the rules for Android 12 and higher WHEN reading what cloud backup excludes THEN the flight logs are`() {
        val rules = builder.parse(File(RULES_FOLDER, "data_extraction_rules.xml"))

        val result = rules.excluded("cloud-backup", FILES_DOMAIN)

        result shouldContain RECORDINGS_FOLDER
    }

    @Tag("REQ-049")
    @Test
    fun `GIVEN the rules for Android 12 and higher WHEN reading what a transfer excludes THEN the flight logs are`() {
        val rules = builder.parse(File(RULES_FOLDER, "data_extraction_rules.xml"))

        val result = rules.excluded("device-transfer", FILES_DOMAIN)

        result shouldContain RECORDINGS_FOLDER
    }

    @Tag("REQ-059")
    @ParameterizedTest
    @ValueSource(strings = [ROUTES_DATABASE, ROUTES_WRITE_AHEAD_LOG, ROUTES_SHARED_MEMORY, ROUTES_LOCK])
    fun `GIVEN the rules for Android 11 and lower WHEN reading what backup excludes THEN the routes file is`(
        file: String,
    ) {
        val rules = builder.parse(File(RULES_FOLDER, "backup_rules.xml"))

        val result = rules.excluded("full-backup-content", DATABASES_DOMAIN)

        result shouldContain file
    }

    @Tag("REQ-059")
    @ParameterizedTest
    @ValueSource(strings = [ROUTES_DATABASE, ROUTES_WRITE_AHEAD_LOG, ROUTES_SHARED_MEMORY, ROUTES_LOCK])
    fun `GIVEN the rules for Android 12 and higher WHEN reading what cloud backup excludes THEN the routes file is`(
        file: String,
    ) {
        val rules = builder.parse(File(RULES_FOLDER, "data_extraction_rules.xml"))

        val result = rules.excluded("cloud-backup", DATABASES_DOMAIN)

        result shouldContain file
    }

    @Tag("REQ-059")
    @ParameterizedTest
    @ValueSource(strings = [ROUTES_DATABASE, ROUTES_WRITE_AHEAD_LOG, ROUTES_SHARED_MEMORY, ROUTES_LOCK])
    fun `GIVEN the rules for Android 12 and higher WHEN reading what a transfer excludes THEN the routes file is`(
        file: String,
    ) {
        val rules = builder.parse(File(RULES_FOLDER, "data_extraction_rules.xml"))

        val result = rules.excluded("device-transfer", DATABASES_DOMAIN)

        result shouldContain file
    }

    @Tag("REQ-065")
    @ParameterizedTest
    @CsvSource(
        "backup_rules.xml, full-backup-content",
        "data_extraction_rules.xml, cloud-backup",
        "data_extraction_rules.xml, device-transfer",
    )
    fun `GIVEN the rules of each Android version WHEN reading what they exclude THEN the signing key is`(
        file: String,
        section: String,
    ) {
        val rules = builder.parse(File(RULES_FOLDER, file))

        val result = rules.excluded(section, FILES_DOMAIN)

        result shouldContain SIGNING_FOLDER
    }

    @Tag("REQ-071")
    @ParameterizedTest
    @CsvSource(
        "backup_rules.xml, full-backup-content",
        "data_extraction_rules.xml, cloud-backup",
        "data_extraction_rules.xml, device-transfer",
    )
    fun `GIVEN the rules of each Android version WHEN reading what they exclude THEN the CoT settings are`(
        file: String,
        section: String,
    ) {
        val rules = builder.parse(File(RULES_FOLDER, file))

        val result = rules.excluded(section, PREFERENCES_DOMAIN)

        result shouldContainAll listOf(COT_PREFERENCES, "$COT_PREFERENCES.bak")
    }

    private fun Document.excluded(section: String, domain: String): List<String> {
        val excludes = (getElementsByTagName(section).item(0) as Element).getElementsByTagName("exclude")
        return (0 until excludes.length)
            .map { excludes.item(it) as Element }
            .filter { it.getAttribute("domain") == domain }
            .map { it.getAttribute("path") }
    }

    private companion object {
        const val RULES_FOLDER = "src/main/res/xml"
        const val FILES_DOMAIN = "file"
        const val DATABASES_DOMAIN = "database"
        const val PREFERENCES_DOMAIN = "sharedpref"

        /** `RECORDINGS_FOLDER` in `:data:vehicle`, internal to it. */
        const val RECORDINGS_FOLDER = "tlogs"

        /** `SIGNING_FOLDER` in `:data:vehicle`, internal to it. */
        const val SIGNING_FOLDER = "signing"

        /** `CotPreferences.FILE` in `:data:cot`, internal to it, as Android names its file. */
        const val COT_PREFERENCES = "gcs_cot.xml"

        /** `RouteDatabase.FILE_NAME` in `:data:route`, internal to it, and the SQLite and Room files beside it. */
        const val ROUTES_DATABASE = "routes.db"
        const val ROUTES_WRITE_AHEAD_LOG = "routes.db-wal"
        const val ROUTES_SHARED_MEMORY = "routes.db-shm"
        const val ROUTES_LOCK = "routes.db.lck"
    }
}
