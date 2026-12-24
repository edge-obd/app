package com.edge.app

import com.edge.core.Cars
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import org.json.JSONException
import org.json.JSONObject

// Trips to a repository of the owner's own at GitHub. Only to a private one: that is asked before anything is sent.
// The requests are "Get a repository", "Get repository content" and "Create or update file contents" of GitHub's REST API.

data class GitHubRepo(val owner: String, val name: String) {
    val page get() = "https://github.com/$owner/$name"
}

private val REPO = Regex("(?:https://(?:www\\.)?github\\.com/)?([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9._-]{1,100}?)(?:\\.git)?/?", RegexOption.IGNORE_CASE)

/** From "name/repository" or the address of its page. Null when it is neither. */
fun gitHubRepo(text: String): GitHubRepo? = REPO.matchEntire(text.trim())?.destructured
    ?.let { (owner, name) -> GitHubRepo(owner, name) }?.takeIf { it.name != "." && it.name != ".." }

/** Where the page for a key opens, filled in as far as GitHub allows. The repository has to be picked there by hand. */
fun gitHubKeyPage(repo: GitHubRepo) = "https://github.com/settings/personal-access-tokens/new" +
    "?name=Edgetastic+phone&description=Sends+trips+to+one+private+repository&target_name=${repo.owner}&expires_in=366&contents=write"

/** One folder for each car and month: GitHub lists no more than 1000 files in a folder. */
fun gitHubPath(file: File): String {
    val month = Regex("_USB_(20\\d\\d)(0[1-9]|1[0-2])\\d\\dT").find(file.name)?.destructured?.let { (year, month) -> "$year-$month" } ?: "no-date"
    return "trips/${Cars.ofFile(file.name).id}/$month/${file.name}" + if (file.name.endsWith(".csv")) ".gz" else ""
}

/** The checksum git itself gives a file. GitHub names it in its answer. */
fun gitSum(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").run {
    update("blob ${bytes.size}\u0000".toByteArray())
    digest(bytes).joinToString("") { "%02x".format(it) }
}

class Answer(val code: Int, val text: String, val busy: Boolean = false)

fun interface GitHubLink {
    /** [path] starts with a slash. [body] is JSON, null for a plain read. */
    fun ask(method: String, path: String, body: String?): Answer
}

/** Only ever talks to api.github.com, over https, and never follows a pointer to another address with the key. */
class GitHubWeb(private val token: String, private val open: (URL) -> java.net.URLConnection) : GitHubLink {
    override fun ask(method: String, path: String, body: String?): Answer {
        val link = open(URL("https://api.github.com$path")) as? HttpsURLConnection ?: throw Refused("GitHub must be reached over https")
        try {
            link.instanceFollowRedirects = false
            link.requestMethod = method
            link.connectTimeout = 15_000
            link.readTimeout = 120_000
            link.setRequestProperty("Authorization", "Bearer $token")
            link.setRequestProperty("Accept", "application/vnd.github.object+json") // Also names the checksum of files over 1 MB.
            link.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            link.setRequestProperty("User-Agent", "Edgetastic")
            if (body != null) {
                val bytes = body.toByteArray()
                link.doOutput = true
                link.setRequestProperty("Content-Type", "application/json")
                link.setFixedLengthStreamingMode(bytes.size)
                link.outputStream.use { it.write(bytes) }
            }
            val code = link.responseCode
            val text = (if (code < 400) link.inputStream else link.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val busy = code == 429 || code == 403 && (link.getHeaderField("Retry-After") != null || link.getHeaderField("X-RateLimit-Remaining") == "0")
            return Answer(code, text, busy)
        } finally {
            link.disconnect()
        }
    }
}

/** Sends files one after the other. GitHub refuses several at the same time. */
class GitHubSender(private val repo: GitHubRepo, private val link: GitHubLink) {
    private var isPrivate = false

    /** Throws unless GitHub says that the repository is private. */
    private fun mustBePrivate() {
        if (isPrivate) return
        val answer = link.ask("GET", "/repos/${repo.owner}/${repo.name}", null)
        if (answer.code != 200) throw problem(answer)
        if (json(answer).opt("private") != true) throw Refused("That repository is not private. Trips only go to a private one")
        isPrivate = true
    }

    /** Throws unless GitHub names the checksum of exactly these bytes. A file that is there already is not sent twice. */
    fun send(file: File, packed: File) {
        mustBePrivate()
        val bytes = if (file.name.endsWith(".csv")) pack(file, packed).let { packed.readBytes() } else file.readBytes()
        val sum = gitSum(bytes)
        val place = "/repos/${repo.owner}/${repo.name}/contents/${gitHubPath(file)}"
        val body = JSONObject().put("message", "Trip").put("content", Base64.getEncoder().encodeToString(bytes))
        var answer = link.ask("PUT", place, body.toString())
        if (answer.code == 422) { // Most likely there is one of that name.
            val there = link.ask("GET", place, null)
            if (there.code != 200) throw problem(if (there.code == 404) answer else there)
            val old = json(there).optString("sha")
            if (old == sum) return
            answer = link.ask("PUT", place, body.put("sha", old).toString())
        }
        if (answer.code != 200 && answer.code != 201) throw problem(answer)
        if (json(answer).optJSONObject("content")?.optString("sha") != sum) throw IOException("GitHub did not confirm the file")
    }

    private fun json(answer: Answer) = try {
        JSONObject(answer.text)
    } catch (ignored: JSONException) {
        throw IOException("GitHub gave an answer that cannot be read")
    }

    private fun problem(answer: Answer): IOException = when {
        answer.busy -> IOException("GitHub asks to wait")
        answer.code == 401 -> Refused("GitHub did not accept the key. It may have run out")
        answer.code == 403 -> Refused("The key may not write there. It needs Contents: read and write")
        answer.code == 404 -> Refused("Not found. Check the name, and that the key was made for this repository")
        answer.code in 300..399 -> Refused("The repository has another name now. Enter that one")
        else -> IOException("GitHub answered ${answer.code}")
    }
}
