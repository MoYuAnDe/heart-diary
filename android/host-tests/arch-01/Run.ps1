param(
    [Parameter(Mandatory=$true)][string]$GradleLib,
    [string]$Java = 'java'
)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/../../..")
$GradleLib = [IO.Path]::GetFullPath($GradleLib)
if (!(Test-Path -LiteralPath $Java -PathType Leaf) -or
    !(Test-Path -LiteralPath "$GradleLib/kotlin-compiler-embeddable-2.0.21.jar" -PathType Leaf)) {
    throw 'Pass -Java and -GradleLib for the existing JDK 17 and Gradle 8.12 library directory.'
}
$out = Join-Path "$repo/.cache/arch-01" ([guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $out | Out-Null
$production = "$repo/android/app/src/main/java/cn/heartdiary/m1/lab"
$hostTests = "$repo/android/host-tests"

# Compile the production declarations used by LabApi and the form validators.
# Their surrounding repositories depend on Android UI, so copy only declarations
# to the scratch directory. A renamed or missing declaration fails this runner.
function Get-Declaration([string]$File, [string]$Start, [string]$Until) {
    $lines = @(Get-Content -Encoding utf8 -LiteralPath "$production/data/$File")
    $matching = @(0..($lines.Count - 1) | Where-Object { $lines[$_] -match $Start })
    if ($matching.Count -ne 1) { throw "Expected one declaration matching $Start in $File" }
    $startIndex = $matching[0]
    $endIndex = $startIndex + 1
    if ($Until) {
        while ($endIndex -lt $lines.Count -and $lines[$endIndex] -notmatch $Until) { $endIndex++ }
        if ($endIndex -eq $lines.Count) { throw "Missing end of declaration matching $Until in $File" }
    }
    $lines[$startIndex..($endIndex - 1)]
}

$today = Get-Declaration 'StoryReading.kt' '^ fun today\('
if ($today -notmatch 'ZoneId\.of\("([^"]+)"\)') {
    throw 'StoryReadingPolicy.today no longer declares its zone as a ZoneId literal.'
}
$businessZone = 'internal val fixtureBusinessZone: ZoneId = ZoneId.of("' + $Matches[1] + '")'
@(
    'package cn.heartdiary.m1.lab.data'
    'import java.security.MessageDigest'
    'import java.time.*'
    'import org.json.JSONObject'
    $businessZone
    (Get-Declaration 'PrivateReads.kt' '^internal fun cacheDigest' '^$')
    (Get-Declaration 'PrivateDraftSync.kt' '^private val draftIdPattern')
    (Get-Declaration 'PrivateDraftSync.kt' '^class PrivateDraftSubmission' '^$')
    (Get-Declaration 'AccountSecurityRepository.kt' '^internal fun accountSecurityApiPathAllowed')
    (Get-Declaration 'MonthlyMemoriesRepository.kt' '^fun monthlyApiPathAllowed')
    (Get-Declaration 'AlbumRepository.kt' '^object AlbumRules' '^fun checkedAlbumId')
    (Get-Declaration 'AlbumRepository.kt' '^fun checkedAlbumId' '^fun albumString')
    (Get-Declaration 'AlbumCommentsRepository.kt' '^private val albumCommentIdPattern' '^internal data class AlbumComment')
    (Get-Declaration 'SuggestionsRepository.kt' '^fun checkedSuggestionId')
    (Get-Declaration 'SuggestionsRepository.kt' '^fun suggestionPath')
    (Get-Declaration 'NotesRepository.kt' '^fun checkedNoteId' '^$')
    (Get-Declaration 'QuestionsRepository.kt' '^fun trimQuestionText')
    (Get-Declaration 'WishesRepository.kt' '^data class WishForm')
    (Get-Declaration 'CommentsRepository.kt' '^data class CommentForm')
    (Get-Declaration 'NotesRepository.kt' '^data class NoteForm')
    'internal object WishValidation {'
    (Get-Declaration 'WishesRepository.kt' '^ fun valid\(f:WishForm\)')
    '}'
    'internal object CommentValidation {'
    (Get-Declaration 'CommentsRepository.kt' '^ fun trimmed\(text:' '^ fun valid\(f:CommentForm\)')
    (Get-Declaration 'CommentsRepository.kt' '^ fun valid\(f:CommentForm\)')
    '}'
    'internal object NoteValidation {'
    (Get-Declaration 'NotesRepository.kt' '^ fun graphemes\(text:')
    (Get-Declaration 'NotesRepository.kt' '^ fun valid\(f:NoteForm\)')
    '}'
) | Set-Content -Encoding utf8 -LiteralPath "$out/Declarations.kt"

@'
package cn.heartdiary.m1.lab
internal object BuildConfig {
    const val API_BASE = "http://127.0.0.1:47831"
    const val DEBUG = false
}
'@ | Set-Content -Encoding utf8 -LiteralPath "$out/BuildConfig.kt"

@'
package org.json
typealias JSONException = groovy.json.JsonException
'@ | Set-Content -Encoding utf8 -LiteralPath "$out/JsonException.kt"

# These note fixtures exercise trim with a single character. Reject input
# that would need the Android ICU runtime to verify grapheme segmentation.
@'
package android.icu.text
import java.util.Locale
class BreakIterator private constructor() {
    private var ready = false
    fun setText(text: String) {
        require(text.codePointCount(0, text.length) == 1) { "Android ICU required for this fixture" }
        ready = true
    }
    fun next(): Int = if (ready) { ready = false; 1 } else DONE
    companion object {
        const val DONE = -1
        fun getCharacterInstance(locale: Locale): BreakIterator {
            require(locale == Locale.ROOT)
            return BreakIterator()
        }
    }
}
'@ | Set-Content -Encoding utf8 -LiteralPath "$out/IcuSingleCharacter.kt"

$jars = @('kotlin-stdlib-2.0.21.jar','kotlinx-coroutines-core-jvm-1.6.4.jar','groovy-3.0.22.jar','groovy-json-3.0.22.jar')
$classpath = ($jars | ForEach-Object { Join-Path $GradleLib $_ }) -join [IO.Path]::PathSeparator
$sources = @(
    "$production/data/EntrySubmissionValidation.kt", "$production/data/EntryRepository.kt",
    "$production/data/DraftRepository.kt", "$production/data/StoryReading.kt", "$production/data/DiaryPagination.kt",
    "$production/data/PrivateDraftForms.kt", "$production/data/DraftContent.kt", "$production/data/DraftLedger.kt",
    "$production/sync/LabApi.kt",
    "$hostTests/read-visibility/Json.kt", "$hostTests/entry-submission/StorageFixture.kt",
    "$hostTests/entry-submission/MediaFixture.kt", "$hostTests/entry-submission/ProtectionFixture.kt",
    "$PSScriptRoot/ContractFixtures.kt", "$PSScriptRoot/FixtureHttp.kt",
    "$out/Declarations.kt", "$out/BuildConfig.kt", "$out/JsonException.kt", "$out/IcuSingleCharacter.kt"
)
& $Java -cp "$GradleLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $Java -cp ("$out/classes" + [IO.Path]::PathSeparator + $classpath) cn.heartdiary.m1.lab.data.ContractFixturesKt "$repo/protocol/fixtures/arch-01"
exit $LASTEXITCODE
