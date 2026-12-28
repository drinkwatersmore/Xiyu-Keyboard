import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Brings the staged Chinese dictionary up to modern Mainland usage before librime's binary tables
 * are prebuilt ({@code scripts/prebuild-rime.sh}). Run from the repository root:
 * {@code java tool/BuildRimeDict.java [staged-rime-dir]}; the default directory is
 * {@code build/rime-prebuilt}. Three passes over the staged files:
 *
 * <ol>
 *   <li>{@code essay.txt}, whose frequencies order the candidates, is reweighted with the counts of
 *       {@code rime-frost} (a corpus of modern Simplified text): the geometric mean where both know
 *       a word, less for a word or character modern text does not use (缐, 咁, 𫔮).
 *   <li>Readings {@code luna_pinyin} lacks are added to words it has (zuo mo for 琢磨).
 *   <li>Words it lacks are added from {@code rime-ice} and {@code rime-frost}.
 * </ol>
 *
 * <p>OpenCC's character table is trimmed with them: a second Simplified form modern text does not use
 * (线 缐 for 線) would otherwise stand beside the first as an equally common candidate.
 *
 * <p>Notes: URLs and SHA-256 checksums come from {@code build-lock.json} ({@code dataSources}) and
 * cached files live under {@code .deps/rime-ice/} and {@code .deps/rime-frost/}. Words are compared
 * in Simplified form (OpenCC's Traditional-to-Simplified tables); headwords keep their Traditional
 * spelling, so Traditional output keeps working. {@code rime-ice} counts are scaled down by
 * {@link #WEIGHT_SCALE} to the scale {@code essay.txt} and {@code rime-frost} share. Exit status: 0
 * on success, 1 on any failure.
 */
public final class BuildRimeDict {
    private static final Path LOCK_FILE = Path.of("build-lock.json");
    private static final String CHARACTERS = "cn_dicts/8105.dict.yaml";
    private static final List<String> LISTS = List.of(CHARACTERS, "cn_dicts/base.dict.yaml", "cn_dicts/ext.dict.yaml");
    private static final int MAX_WORD_CODEPOINTS = 16;
    private static final double WEIGHT_SCALE = 25.0;
    private static final long MIN_MERGED_WEIGHT = 15L;
    /** The most a word only {@code rime-ice} counts can weigh: its counts saturate. */
    private static final long MAX_ICE_ONLY_WEIGHT = 2000L;
    /** What a frequency is divided by when no modern list has the word, or the character. */
    private static final long UNLISTED_WORD = 3L;
    private static final long UNLISTED_CHARACTER = 50L;
    /** The least {@code rime-frost} count that keeps a character's alternative Simplified form. */
    private static final long MIN_ALTERNATIVE = 100L;
    /** librime writes a word's readings from its characters' readings of at least this share. */
    private static final double ENCODED_SHARE = 5.0;

    /** One entry of a Rime word list: the word, its syllables joined by spaces, and its count (-1: none given). */
    private record Entry(String word, String code, long count) {}

    /** What the staged dictionary has: words and word-reading pairs in Simplified form. */
    private static final class Staged {
        final Set<String> syllabary = new HashSet<>();
        /** Simplified word to the headword the dictionary or essay writes it with. */
        final Map<String, String> headwords = new HashMap<>();
        /** Words with rows of their own; the rest of {@link #headwords} are encoded by librime. */
        final Set<String> listed = new HashSet<>();
        /** Simplified word, a tab and its reading. */
        final Set<String> pairs = new HashSet<>();
        /** Character, a tab and a reading librime uses to encode words. */
        final Set<String> encoding = new HashSet<>();
    }

    /**
     * Runs the three passes described above on a staged dictionary.
     * Inputs: {@code args[0]} — optional staged Rime directory.
     * Side effects: downloads missing inputs into {@code .deps/}; rewrites {@code essay.txt} and
     * {@code luna_pinyin.dict.yaml} in the staged directory.
     */
    public static void main(String[] args) {
        Path stagedDir = Path.of(args.length > 0 ? args[0] : "build/rime-prebuilt");
        try {
            Path dictPath = stagedDir.resolve("luna_pinyin.dict.yaml");
            Path essayPath = stagedDir.resolve("essay.txt");
            Path openccDir = stagedDir.resolve("opencc");
            if (!Files.isRegularFile(dictPath) || !Files.isRegularFile(essayPath)) {
                throw new IOException("staged Rime data missing in " + stagedDir);
            }

            Map<Integer, String> t2sChars = loadCharMap(openccDir.resolve("TSCharacters.txt"));
            Map<String, String> t2sPhrases = loadPhraseMap(openccDir.resolve("TSPhrases.txt"));
            List<Entry> ice = readLists(resolveLists("rime-ice"));
            List<Entry> frost = readLists(resolveLists("rime-frost"));
            Map<String, Long> counts = new HashMap<>();
            for (Entry entry : frost) counts.merge(entry.word(), Math.max(0, entry.count()), Math::max);
            Set<String> modern = new HashSet<>(counts.keySet());
            for (Entry entry : ice) modern.add(entry.word());
            Map<String, Set<String>> readings = new HashMap<>();
            for (Entry entry : frost) readings.computeIfAbsent(entry.word(), w -> new HashSet<>()).add(entry.code());
            for (Entry entry : ice) readings.computeIfAbsent(entry.word(), w -> new HashSet<>()).add(entry.code());

            Staged staged = new Staged();
            List<String> rows = readBaseDictionary(dictPath, t2sChars, t2sPhrases, readings, staged);
            Map<String, Long> weights = reweightEssay(essayPath, t2sChars, t2sPhrases, counts, modern, staged);

            trimCharacterForms(openccDir.resolve("TSCharacters.txt"), counts);

            long[] added = new long[2];
            Set<String> encoded = new HashSet<>();
            for (Entry entry : frost) append(entry, counts, weights, staged, encoded, rows, added);
            for (Entry entry : ice) append(entry, counts, weights, staged, encoded, rows, added);
            Files.write(dictPath, rows, StandardCharsets.UTF_8);
            System.out.println("rime dict: reweighted " + weights.size() + " words, added " + added[0]
                    + " readings and " + added[1] + " words");
        } catch (IOException | InterruptedException e) {
            System.err.println("build-rime-dict: " + e.getMessage());
            System.exit(1);
        }
    }

    /** Resolves and verifies one source's pinned lists against {@code build-lock.json}. */
    @SuppressWarnings("unchecked")
    private static List<Path> resolveLists(String source) throws IOException, InterruptedException {
        Map<String, Object> lock = (Map<String, Object>) Json.parse(Files.readString(LOCK_FILE, StandardCharsets.UTF_8));
        Map<String, Object> dataSources = (Map<String, Object>) lock.get("dataSources");
        Map<String, Object> pinned = (Map<String, Object>) dataSources.get(source);
        String base = (String) pinned.get("base");
        Map<String, Object> hashes = (Map<String, Object>) pinned.get("sha256");

        List<Path> paths = new ArrayList<>(LISTS.size());
        for (String key : LISTS) {
            String expectedSha = (String) hashes.get(key);
            if (expectedSha == null) throw new IOException("missing sha256 pin for " + source + " " + key);
            String fileName = Path.of(key).getFileName().toString();
            paths.add(ensureFile(base + key, Path.of(".deps", source, fileName), expectedSha));
        }
        return paths;
    }

    /** Reads the Han-only entries of Rime word lists, in file order. */
    private static List<Entry> readLists(List<Path> files) throws IOException {
        List<Entry> entries = new ArrayList<>();
        for (Path file : files) {
            try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                boolean body = false;
                String line;
                while ((line = r.readLine()) != null) {
                    if (!body) {
                        body = "...".equals(line.trim());
                        continue;
                    }
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] columns = line.split("\t");
                    if (columns.length < 2 || !isHanWord(columns[0])) continue;
                    entries.add(new Entry(columns[0], columns[1].trim(), parseCount(columns.length > 2 ? columns[2] : "")));
                }
            }
        }
        return entries;
    }

    /** Returns target if present with expected SHA-256, otherwise downloads and verifies it. */
    private static Path ensureFile(String url, Path target, String sha256)
            throws IOException, InterruptedException {
        if (Files.isRegularFile(target) && sha256(target).equals(sha256)) return target;
        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        HttpResponse<InputStream> response = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL).build()
                .send(HttpRequest.newBuilder(URI.create(url)).build(),
                        HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) throw new IOException(url + ": HTTP " + response.statusCode());
        try (InputStream in = response.body()) {
            Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
        }
        String got = sha256(part);
        if (!got.equals(sha256)) {
            Files.deleteIfExists(part);
            throw new IOException(url + ": sha256 " + got + ", expected " + sha256);
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    /** Loads single-character Traditional-to-Simplified mappings from OpenCC's TSCharacters.txt. */
    private static Map<Integer, String> loadCharMap(Path file) throws IOException {
        Map<Integer, String> map = new HashMap<>();
        if (!Files.isRegularFile(file)) return map;
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String key = line.substring(0, tab);
                if (key.codePointCount(0, key.length()) != 1) continue;
                String val = line.substring(tab + 1).trim();
                int space = val.indexOf(' ');
                map.put(key.codePointAt(0), space > 0 ? val.substring(0, space) : val);
            }
        }
        return map;
    }

    /**
     * Drops from OpenCC's {@code TSCharacters.txt} every alternative Simplified form of a character
     * that {@code rime-frost} counts less than {@link #MIN_ALTERNATIVE} times; the first form stays.
     */
    private static void trimCharacterForms(Path file, Map<String, Long> counts) throws IOException {
        if (!Files.isRegularFile(file)) return;
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int tab = line.indexOf('\t');
            if (line.startsWith("#") || tab <= 0) continue;
            String[] forms = line.substring(tab + 1).trim().split(" ");
            StringBuilder kept = new StringBuilder(line.substring(0, tab + 1)).append(forms[0]);
            for (int f = 1; f < forms.length; f++) {
                if (counts.getOrDefault(forms[f], 0L) >= MIN_ALTERNATIVE) kept.append(' ').append(forms[f]);
            }
            lines.set(i, kept.toString());
        }
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    /** Loads phrase-level Traditional-to-Simplified mappings from OpenCC's TSPhrases.txt. */
    private static Map<String, String> loadPhraseMap(Path file) throws IOException {
        Map<String, String> map = new HashMap<>();
        if (!Files.isRegularFile(file)) return map;
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String key = line.substring(0, tab);
                String val = line.substring(tab + 1).trim();
                int space = val.indexOf(' ');
                map.put(key, space > 0 ? val.substring(0, space) : val);
            }
        }
        return map;
    }

    /** Maps Traditional headwords to Simplified using OpenCC phrase and character tables. */
    private static String toSimplified(String text, Map<Integer, String> chars, Map<String, String> phrases) {
        String phrase = phrases.get(text);
        if (phrase != null) return phrase;
        StringBuilder sb = null;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int len = Character.charCount(cp);
            String rep = chars.get(cp);
            if (rep != null) {
                if (sb == null) {
                    sb = new StringBuilder(text.length());
                    sb.append(text, 0, i);
                }
                sb.append(rep);
            } else if (sb != null) {
                sb.append(text, i, i + len);
            }
            i += len;
        }
        return sb != null ? sb.toString() : text;
    }

    /**
     * Reads {@code luna_pinyin}'s rows into {@code staged}.
     * Inputs: {@code readings}, the readings modern lists give each Simplified word.
     * Returns: the file's lines. A character's reading modern text does not use (qian for 咁, or for
     * 干, the Simplified form of 乾) gets one percent, so it is offered last and encodes no words.
     */
    private static List<String> readBaseDictionary(
            Path dictPath,
            Map<Integer, String> t2sChars,
            Map<String, String> t2sPhrases,
            Map<String, Set<String>> readings,
            Staged staged
    ) throws IOException {
        List<String> rows = new ArrayList<>(Files.readAllLines(dictPath, StandardCharsets.UTF_8));
        Map<String, Integer> characterRows = new HashMap<>();
        boolean body = false;
        for (String line : rows) {
            if (!body) {
                body = "...".equals(line.trim());
                continue;
            }
            int tab = line.indexOf('\t');
            if (line.startsWith("#") || tab <= 0) continue;
            String word = line.substring(0, tab);
            if (word.codePointCount(0, word.length()) == 1) characterRows.merge(word, 1, Integer::sum);
        }
        body = false;
        for (int i = 0; i < rows.size(); i++) {
            String line = rows.get(i);
            if (!body) {
                body = "...".equals(line.trim());
                continue;
            }
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] columns = line.split("\t");
            if (columns.length < 2) continue;
            String word = columns[0];
            String code = columns[1].trim();
            for (String s : code.split(" ")) {
                if (!s.isEmpty()) staged.syllabary.add(s);
            }
            String simplified = toSimplified(word, t2sChars, t2sPhrases);
            staged.headwords.putIfAbsent(simplified, word);
            staged.listed.add(simplified);
            staged.pairs.add(simplified + "\t" + code);
            if (word.codePointCount(0, word.length()) != 1) continue;
            double share = 100;
            boolean shared = columns.length > 2 && columns[2].endsWith("%");
            if (shared) share = Double.parseDouble(columns[2].substring(0, columns[2].length() - 1));
            Set<String> known = readings.get(simplified);
            boolean several = characterRows.get(word) > 1;
            if (known != null ? !known.contains(code) : several && !shared && !firstReading(rows, i, word)) {
                share = Math.min(share, 1);
                rows.set(i, word + "\t" + code + "\t" + (share < 1 ? columns[2] : "1%"));
            }
            if (share >= ENCODED_SHARE) staged.encoding.add(simplified + "\t" + code);
        }
        return rows;
    }

    /** Whether row {@code index} is the first of a character's consecutive rows. */
    private static boolean firstReading(List<String> rows, int index, String word) {
        return index == 0 || !rows.get(index - 1).startsWith(word + "\t");
    }

    /**
     * Rewrites {@code essay.txt} with modern frequencies.
     * Inputs: {@code counts}, {@code rime-frost}'s; {@code modern}, every word a modern list has.
     * Returns: each Simplified word's new weight (the largest of its headwords).
     * Side effects: records the headwords in {@code staged}.
     */
    private static Map<String, Long> reweightEssay(
            Path essayPath,
            Map<Integer, String> t2sChars,
            Map<String, String> t2sPhrases,
            Map<String, Long> counts,
            Set<String> modern,
            Staged staged
    ) throws IOException {
        Map<String, Long> weights = new HashMap<>();
        List<String> lines = Files.readAllLines(essayPath, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String word = line.substring(0, tab);
            long old = parseCount(line.substring(tab + 1));
            String simplified = toSimplified(word, t2sChars, t2sPhrases);
            boolean character = simplified.codePointCount(0, simplified.length()) == 1;
            Long count = counts.get(simplified);
            long weight;
            if (count != null) {
                weight = old <= 0 ? count / 2 : Math.round(Math.sqrt((double) old * Math.max(1, count)));
            } else if (modern.contains(simplified) || !isHanWord(simplified)) {
                weight = old;
            } else {
                weight = old / (character ? UNLISTED_CHARACTER : UNLISTED_WORD);
            }
            weight = Math.max(old > 0 || count != null ? 1 : 0, weight);
            lines.set(i, word + "\t" + weight);
            weights.merge(simplified, weight, Math::max);
            staged.headwords.putIfAbsent(simplified, word);
        }
        Files.write(essayPath, lines, StandardCharsets.UTF_8);
        return weights;
    }

    /**
     * Adds one modern entry's word, or its reading, when the dictionary lacks it.
     * Inputs: {@code encoded}, the words already given a row for librime to encode.
     * Side effects: appends to {@code rows}; counts readings and words in {@code added}.
     */
    private static void append(
            Entry entry,
            Map<String, Long> counts,
            Map<String, Long> weights,
            Staged staged,
            Set<String> encoded,
            List<String> rows,
            long[] added
    ) {
        String word = entry.word();
        String code = validCode(entry.code(), word.codePointCount(0, word.length()), staged.syllabary);
        if (code == null || staged.pairs.contains(word + "\t" + code)) return;
        String headword = staged.headwords.get(word);
        if (headword == null) {
            Long count = counts.get(word);
            long weight = count != null && count > 0
                    ? count
                    : Math.clamp(Math.round(entry.count() / WEIGHT_SCALE), MIN_MERGED_WEIGHT, MAX_ICE_ONLY_WEIGHT);
            rows.add(word + "\t" + code + "\t" + weight);
            staged.pairs.add(word + "\t" + code);
            staged.listed.add(word);
            added[1]++;
            return;
        }
        if (word.codePointCount(0, word.length()) == 1) return;  // a character's shares stay luna_pinyin's
        if (!staged.listed.contains(word)) {
            if (encodes(word, code, staged)) return;
            // A row of its own stops librime from encoding the word, so ask for that as well.
            if (encoded.add(word)) rows.add(headword);
        }
        rows.add(headword + "\t" + code + "\t" + Math.max(1, weights.getOrDefault(word, MIN_MERGED_WEIGHT)));
        staged.pairs.add(word + "\t" + code);
        added[0]++;
    }

    /** Whether librime writes {@code code} for {@code word} from the readings of its characters. */
    private static boolean encodes(String word, String code, Staged staged) {
        String[] syllables = code.split(" ");
        int i = 0;
        for (int at = 0; at < word.length(); at += Character.charCount(word.codePointAt(at))) {
            if (!staged.encoding.contains(Character.toString(word.codePointAt(at)) + "\t" + syllables[i++])) return false;
        }
        return true;
    }

    /** Returns true if every code point in {@code word} is a Han ideograph and length is in bounds. */
    private static boolean isHanWord(String word) {
        int cpCount = word.codePointCount(0, word.length());
        if (cpCount < 1 || cpCount > MAX_WORD_CODEPOINTS) return false;
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.HAN) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    /** Validates and space-normalizes {@code code} against the expected syllable count and syllabary. */
    private static String validCode(String code, int expectedCount, Set<String> syllabary) {
        if (code.isEmpty()) return null;
        String[] parts = code.split(" ");
        List<String> out = new ArrayList<>(expectedCount);
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!syllabary.contains(p)) return null;
            out.add(p);
        }
        return out.size() == expectedCount ? String.join(" ", out) : null;
    }

    /** Parses a list's count, or returns -1 when the column is empty, a share or not a number. */
    private static long parseCount(String raw) {
        try {
            double v = Double.parseDouble(raw.trim());
            return Double.isFinite(v) && v >= 0 ? Math.round(v) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Computes the lower-case hex SHA-256 digest of a file by streaming. */
    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            try (InputStream in = Files.newInputStream(file)) {
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Minimal JSON reader for {@code build-lock.json}. */
    private static final class Json {
        private final String s;
        private int p;

        private Json(String s) {
            this.s = s;
        }

        static Object parse(String s) throws IOException {
            Json j = new Json(s);
            Object v = j.value();
            j.ws();
            if (j.p != j.s.length()) throw new IOException("trailing JSON content");
            return v;
        }

        private void ws() {
            while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++;
        }

        private char next() throws IOException {
            ws();
            if (p >= s.length()) throw new IOException("unexpected end of JSON");
            return s.charAt(p);
        }

        private Object value() throws IOException {
            return switch (next()) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't', 'f' -> bool();
                case 'n' -> nul();
                default -> number();
            };
        }

        private Map<String, Object> object() throws IOException {
            p++;
            Map<String, Object> m = new LinkedHashMap<>();
            if (next() == '}') {
                p++;
                return m;
            }
            while (true) {
                String k = string();
                if (next() != ':') throw new IOException("expected ':' in JSON object");
                p++;
                m.put(k, value());
                char c = next();
                if (c == '}') {
                    p++;
                    return m;
                }
                if (c != ',') throw new IOException("expected ',' or '}' in JSON object");
                p++;
            }
        }

        private List<Object> array() throws IOException {
            p++;
            List<Object> list = new ArrayList<>();
            if (next() == ']') {
                p++;
                return list;
            }
            while (true) {
                list.add(value());
                char c = next();
                if (c == ']') {
                    p++;
                    return list;
                }
                if (c != ',') throw new IOException("expected ',' or ']' in JSON array");
                p++;
            }
        }

        private String string() throws IOException {
            if (next() != '"') throw new IOException("expected '\"' in JSON string");
            p++;
            StringBuilder out = new StringBuilder();
            while (p < s.length()) {
                char c = s.charAt(p++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (p >= s.length()) throw new IOException("unterminated escape in JSON string");
                    char e = s.charAt(p++);
                    switch (e) {
                        case '"', '\\', '/' -> out.append(e);
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            out.append((char) Integer.parseInt(s.substring(p, p + 4), 16));
                            p += 4;
                        }
                        default -> throw new IOException("bad JSON escape: \\" + e);
                    }
                } else {
                    out.append(c);
                }
            }
            throw new IOException("unterminated JSON string");
        }

        private Boolean bool() throws IOException {
            if (s.startsWith("true", p)) {
                p += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", p)) {
                p += 5;
                return Boolean.FALSE;
            }
            throw new IOException("invalid JSON boolean");
        }

        private Object nul() throws IOException {
            if (!s.startsWith("null", p)) throw new IOException("invalid JSON null");
            p += 4;
            return null;
        }

        private Number number() throws IOException {
            int start = p;
            while (p < s.length() && "-0123456789.eE+".indexOf(s.charAt(p)) >= 0) p++;
            String num = s.substring(start, p);
            try {
                return Long.parseLong(num);
            } catch (NumberFormatException e) {
                try {
                    return Double.parseDouble(num);
                } catch (NumberFormatException ex) {
                    throw new IOException("invalid JSON number: " + num);
                }
            }
        }
    }
}
