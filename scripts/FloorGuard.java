// FloorGuard: diff-scoped enforcement of the CONSTRAINTS.md Floor, plus C9 (XML factories).
// Java single-file port of the agent-skills floor-guard reference; same contract.
//
// Usage: java scripts/FloorGuard.java [--base <ref>]     (default base: origin/main)
// Exit:  0 clean, 1 at least one violation, 2 could not run. A 2 never reads as a 0.
//
// ponytail: regex-shallow by design. It catches the cheap-road-to-green moves, not a determined
// human hiding a change. Move to a real runner if it outgrows ~400 lines.

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FloorGuard {

    private static final String EMPTY_TREE = "4b825dc642cb6eb9a060e54bf8d69288fbee4904";

    record Line(String file, String text) {}
    record Finding(String rule, String file, String text) {}
    record Threshold(double n, String dir) {}

    // --- Patterns (Java / Maven / shell / CI). Extend here, keep the plumbing as-is. ---

    /** Floor: no skipped or disabled tests, no silenced checks. Any file except the excluded ones. */
    private static final Pattern SILENCED = Pattern.compile(
            "@Disabled\\b|@DisabledIf|@DisabledOn|@DisabledFor|Assumptions\\.assume|\\bassume(True|False|That)\\("
            + "|skipTests|maven\\.test\\.skip|skipITs|testFailureIgnore|<skip>\\s*true\\s*</skip>"
            + "|\\|\\|\\s*(true|:)\\s*$|continue-on-error|--exit-code[ =]0\\b|^\\s*set \\+e\\b"
            + "|golden\\.update=true");
    /** gitleaks:allow lines usually sit on a secret: report the location, never the text. */
    private static final Pattern GITLEAKS_ALLOW = Pattern.compile("gitleaks:allow");
    /** A --severity line that no longer includes HIGH has been lowered. */
    private static final Pattern SEVERITY = Pattern.compile("--severity");

    /** Floor: no unfinished work, src/main only. */
    private static final Pattern STUBS = Pattern.compile(
            "throw new UnsupportedOperationException|catch\\s*\\([^)]*\\)\\s*\\{\\s*}|\\bTODO\\b|\\bFIXME\\b");

    /** Floor: no payload logging by default. */
    private static final Pattern PAYLOAD_LOGGING_ANY = Pattern.compile(
            "LoggingFeature|LoggingInInterceptor|LoggingOutInterceptor|<artifactId>\\s*cxf-rt-features-logging"
            + "|payloads\\s*[:=]\\s*true|org\\.apache\\.cxf.*\\b(DEBUG|TRACE|debug|trace)\\b");
    // ponytail: a log call naming a payload-ish word is flagged even if it only logs a size.
    // Rename the variable or log the size under another name; add a .constraintsignore if this gets noisy.
    private static final Pattern PAYLOAD_LOG_CALL = Pattern.compile(
            "\\b(log|logger|LOG|LOGGER)\\.(trace|debug|info|warn|error)\\(.*\\b(payload|envelope|body|getBody|soapMessage)\\b",
            Pattern.CASE_INSENSITIVE);

    /** Tests: deleted test files and removed assertions. */
    private static final Pattern TEST_FILE = Pattern.compile("/src/test/.*(Test|IT)\\.java$|^src/test/.*(Test|IT)\\.java$");
    private static final Pattern ASSERTION = Pattern.compile("\\b(assert\\w*|verify|expect\\w*)\\s*\\(|\\bassert\\s");

    /** C9: XML/XSLT factories only inside com.teknuro.bridge.xml. */
    private static final Pattern XML_FACTORY = Pattern.compile(
            "(DocumentBuilderFactory|SAXParserFactory|XMLInputFactory|TransformerFactory|SchemaFactory)\\.new(Default)?(Instance|Factory)"
            + "|new\\s+Processor\\s*\\(");

    /** Golden files must move together with a mapping change in the same connector. */
    private static final Pattern GOLDEN = Pattern.compile("^connectors/([^/]+)/.*/golden/");
    private static final Pattern MAPPING = Pattern.compile("\\.(xsl|xslt|xsd|wsdl)$|connector\\.yaml$");

    private static final Pattern IGNORE_FILE = Pattern.compile("(^|/)\\.(trivyignore|gitleaksignore)$");

    /** Files that legitimately contain the patterns above as text: this script, docs, vendored Maven Wrapper. */
    private static boolean excluded(String f) {
        return f.equals("scripts/FloorGuard.java") || f.endsWith(".md") || f.equals("mvnw") || f.equals("mvnw.cmd");
    }

    // --- git plumbing ---

    private static String git(boolean diffExit, String... args) {
        var cmd = new ArrayList<String>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        try {
            var p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code == 0 || (diffExit && code == 1)) return out;
            return null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static void bail(String msg) {
        System.err.println("floor-guard: " + msg);
        System.exit(2);
    }

    public static void main(String[] args) throws IOException {
        selfCheck();
        String base = "origin/main";
        for (int i = 0; i < args.length; i++) if (args[i].equals("--base") && i + 1 < args.length) base = args[i + 1];

        String top = git(false, "rev-parse", "--show-toplevel");
        if (top == null) bail("not inside a git work tree");
        Path root = Path.of(top.trim());

        // No commits yet: everything is new, compare against the empty tree.
        String mergeBase;
        if (git(false, "rev-parse", "--verify", "-q", "HEAD") == null) {
            mergeBase = EMPTY_TREE;
        } else {
            String mb = git(false, "-C", root.toString(), "merge-base", base, "HEAD");
            if (mb == null) bail("no merge base against " + base + " (pass --base <ref>)");
            mergeBase = mb.trim();
        }

        String tracked = git(false, "-C", root.toString(), "diff", "--unified=0", mergeBase, "--");
        if (tracked == null) bail("could not diff against " + mergeBase);
        String untrackedList = git(false, "-C", root.toString(), "ls-files", "--others", "--exclude-standard");
        if (untrackedList == null) bail("could not list untracked files");
        var diff = new StringBuilder(tracked);
        for (String f : untrackedList.split("\n")) {
            if (f.isBlank()) continue;
            String d = git(true, "-C", root.toString(), "diff", "--no-index", "--unified=0", "/dev/null", f);
            if (d == null) bail("could not diff untracked file " + f);
            diff.append('\n').append(d);
        }

        // Walk the diff. ---/+++ are headers only between `diff` and the first @@ of a file.
        var added = new ArrayList<Line>();
        var removed = new ArrayList<Line>();
        var deleted = new ArrayList<String>();
        var changed = new HashSet<String>();
        var created = new HashSet<String>();
        String file = "", oldFile = "";
        boolean inHeader = false;
        for (String line : diff.toString().split("\n", -1)) {
            if (line.startsWith("diff ")) inHeader = true;
            else if (line.startsWith("@@")) inHeader = false;
            else if (inHeader) {
                if (line.startsWith("--- ")) oldFile = pathOf(line.substring(4));
                else if (line.startsWith("+++ ")) {
                    String newFile = pathOf(line.substring(4));
                    file = newFile.equals("/dev/null") ? oldFile : newFile;
                    if (newFile.equals("/dev/null")) deleted.add(file);
                    if (oldFile.equals("/dev/null")) created.add(file);
                    changed.add(file);
                }
            } else if (line.startsWith("+")) added.add(new Line(file, line.substring(1)));
            else if (line.startsWith("-")) removed.add(new Line(file, line.substring(1)));
        }

        var findings = new ArrayList<Finding>();

        for (Line l : added) {
            String f = l.file(), t = l.text();
            if (IGNORE_FILE.matcher(f).find() && !t.isBlank() && !t.trim().startsWith("#")) {
                findings.add(new Finding("new-ignore-entry", f, "(needs a row in CONSTRAINTS.md Exceptions)"));
            }
            if (isConstraints(f) && isException(t)) findings.add(new Finding("new-exception", f, t));
            if (excluded(f)) continue;
            if (GITLEAKS_ALLOW.matcher(t).find()) findings.add(new Finding("silenced-checker", f, "gitleaks:allow (text redacted)"));
            else if (SILENCED.matcher(t).find()) findings.add(new Finding("silenced-checker", f, t));
            if (SEVERITY.matcher(t).find() && !t.contains("HIGH")) findings.add(new Finding("severity-lowered", f, t));
            if (f.contains("src/main/")) {
                if (STUBS.matcher(t).find()) findings.add(new Finding("unfinished-work", f, t));
                if (PAYLOAD_LOG_CALL.matcher(t).find()) findings.add(new Finding("payload-logging", f, t));
            }
            if (PAYLOAD_LOGGING_ANY.matcher(t).find()) findings.add(new Finding("payload-logging", f, t));
        }

        for (String f : deleted) if (TEST_FILE.matcher(f).find()) findings.add(new Finding("test-deleted", f, "file deleted"));
        // A removed assertion is allowed only as an expected-value update: the same file adds a line that is identical
        // except for the arguments of the final matcher call (same subject, same matcher). Each added line pairs once.
        var replacements = new ArrayList<Line>();
        for (Line l : added) if (ASSERTION.matcher(l.text()).find()) replacements.add(l);
        for (Line l : removed) {
            if (TEST_FILE.matcher(l.file()).find() && !deleted.contains(l.file()) && ASSERTION.matcher(l.text()).find()) {
                String shape = matcherShape(l.text());
                Line pair = shape == null ? null : replacements.stream()
                        .filter(a -> a.file().equals(l.file()) && shape.equals(matcherShape(a.text()))).findFirst().orElse(null);
                if (pair != null) replacements.remove(pair);
                else findings.add(new Finding("assertion-removed", l.file(), l.text()));
            }
        }

        // An existing golden file is changed or deleted only together with a mapping change in the same connector.
        // A new golden file adds an expectation; it can't rewrite one to match, so it is allowed on its own.
        Set<String> goldenConnectors = new HashSet<>();
        for (String f : changed) {
            if (created.contains(f)) continue;
            Matcher m = GOLDEN.matcher(f);
            if (m.find()) goldenConnectors.add(m.group(1));
        }
        for (String c : goldenConnectors) {
            boolean mappingChanged = changed.stream()
                    .anyMatch(f -> f.startsWith("connectors/" + c + "/") && !GOLDEN.matcher(f).find() && MAPPING.matcher(f).find());
            if (!mappingChanged) {
                findings.add(new Finding("golden-without-mapping-change", "connectors/" + c, "existing golden files changed, no .xsl/.xsd/.wsdl/connector.yaml change"));
            }
        }

        checkConstraintsFile(added, removed, findings);
        checkXmlFactories(root, findings);

        if (findings.isEmpty()) {
            System.out.println("floor-guard: clean");
            System.exit(0);
        }
        System.err.println("floor-guard: " + findings.size() + " floor violation(s):");
        for (Finding f : findings) {
            String text = f.text().strip();
            System.err.printf("  [%s] %s: %s%n", f.rule(), f.file(), text.length() > 120 ? text.substring(0, 120) : text);
        }
        System.err.println("\nEach is a move that lowers the bar. Fix the code, or route it through a tracked exception.");
        System.exit(1);
    }

    /**
     * The line with the final matcher call's arguments blanked: {@code assertThat(x).containsExactly("a");} →
     * {@code assertThat(x).containsExactly(…)}. {@code null} (never paired) unless the line is an AssertJ chain that
     * starts with {@code assertThat(}/{@code assertThatThrownBy(}, so the subject is part of the shape, and ends in a
     * matcher that isn't itself {@code assert*}/{@code verify}/{@code expect*}: in {@code golden.assertJson(expected,
     * actual)} or {@code assertTrue(x)} the checked value is an argument, and blanking it would allow a tautology.
     * String and char literals are skipped when matching parentheses.
     */
    static String matcherShape(String line) {
        String s = line.strip();
        if (!ASSERTJ_CHAIN.matcher(s).lookingAt()) return null;
        if (s.endsWith(";")) s = s.substring(0, s.length() - 1).stripTrailing();
        if (!s.endsWith(")")) return null;
        int close = s.length() - 1, open = -1;
        var opens = new java.util.ArrayDeque<Integer>();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') {
                for (i++; i < s.length() && s.charAt(i) != c; i++) if (s.charAt(i) == '\\') i++;
            } else if (c == '(') {
                opens.push(i);
            } else if (c == ')') {
                if (opens.isEmpty()) return null;
                int o = opens.pop();
                if (i == close) open = o;
            }
        }
        if (open < 0 || !opens.isEmpty()) return null;
        int name = open;
        while (name > 0 && Character.isJavaIdentifierPart(s.charAt(name - 1))) name--;
        if (name == open || name == 0 || s.charAt(name - 1) != '.') return null;
        if (ASSERTING_CALL.matcher(s.substring(name, open)).matches()) return null;
        return s.substring(0, open) + "(…)";
    }

    private static final Pattern ASSERTJ_CHAIN = Pattern.compile("(Assertions\\.)?assertThat(ThrownBy)?\\(");
    private static final Pattern ASSERTING_CALL = Pattern.compile("assert\\w*|verify|expect\\w*");

    /** The exemption must stay narrow: a broken {@link #matcherShape} stops the guard instead of passing silently. */
    private static void selfCheck() {
        String[][] same = {
            {"assertThat(x).containsExactly(\"a\");", "assertThat(x).containsExactly(\"a\", \"b\");"}};
        String[][] different = {
            {"assertThat(x).containsExactly(\"a\");", "assertThat(y).containsExactly(\"a\");"},
            {"assertThat(x).containsExactly(\"a\");", "assertThat(x).isNotEmpty();"}};
        String[] neverPaired = {
            "golden.assertJson(\"found/response.json\", mapper.toJson(r));",
            "Assertions.assertTrue(x);", "assertTrue(x);",
            "verify(client).send(eq(\"P1\"));"};
        for (String[] p : same) if (matcherShape(p[0]) == null || !matcherShape(p[0]).equals(matcherShape(p[1]))) bail("self-check: " + p[1]);
        for (String[] p : different) if (matcherShape(p[0]).equals(matcherShape(p[1]))) bail("self-check: " + p[1]);
        for (String line : neverPaired) if (matcherShape(line) != null) bail("self-check: " + line);
    }

    private static String pathOf(String s) {
        return s.replaceFirst("^[ab]/", "");
    }

    private static boolean isConstraints(String f) {
        return f.equals("CONSTRAINTS.md");
    }

    private static boolean isException(String t) {
        return t.trim().matches("^\\| *E\\d+ *\\|.*");
    }

    // --- CONSTRAINTS.md: a rule removed or a threshold loosened (ported from the reference). ---

    private static final Pattern MIN_BEFORE = Pattern.compile("(>=|>|≥|at least|minimum|\\bmin\\b|no less than|not fall|not drop)\\s*$");
    private static final Pattern MAX_BEFORE = Pattern.compile("(<=|<|≤|at most|maximum|\\bmax\\b|no more than|under|below|not grow|not exceed)\\s*$");
    private static final Pattern MIN_AFTER = Pattern.compile("^\\s*\\S*\\s*(or more|or higher|must not fall|must not drop)");
    private static final Pattern MAX_AFTER = Pattern.compile("^\\s*\\S*\\s*(or less|or lower|must not grow|must not exceed)");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

    private static String ruleKey(String t) {
        String s = t.trim();
        if (s.startsWith("|")) {
            for (String cell : s.split("\\|")) if (!cell.isBlank()) return cell.trim();
            return "";
        }
        if (s.startsWith("- ") || s.startsWith("* ")) return s.substring(2).split(":", 2)[0].trim();
        return null; // prose, headings, dates: not a rule
    }

    /** Placeholder rows such as `| — | — |` are not rules; replacing them is not a removal. */
    private static String ruleKeyOrNull(String t) {
        String k = ruleKey(t);
        return k == null || k.isEmpty() || k.matches("[—\\-]+") ? null : k;
    }

    private static List<Threshold> thresholds(String t) {
        var out = new ArrayList<Threshold>();
        Matcher m = NUMBER.matcher(t);
        while (m.find()) {
            String before = t.substring(Math.max(0, m.start() - 24), m.start()).toLowerCase();
            String after = t.substring(m.end(), Math.min(t.length(), m.end() + 40)).toLowerCase();
            String dir = MIN_BEFORE.matcher(before).find() || MIN_AFTER.matcher(after).find() ? "min"
                    : MAX_BEFORE.matcher(before).find() || MAX_AFTER.matcher(after).find() ? "max" : null;
            out.add(new Threshold(Double.parseDouble(m.group()), dir));
        }
        return out;
    }

    /** Phases in order (CONSTRAINTS.md "Current phase:" and the C4 "Required from" column). */
    private static final List<String> PHASES = List.of("slice", "mvp");
    private static final Pattern PHASE_LINE = Pattern.compile("^Current phase:\\s*(\\S+)\\s*$");

    private static void checkConstraintsFile(List<Line> added, List<Line> removed, List<Finding> findings) {
        // The phase may only move forward. Removing the line is silent: RequiredTests then uses the strictest phase.
        for (Line r : removed) {
            Matcher was = PHASE_LINE.matcher(r.text().trim());
            if (!isConstraints(r.file()) || !was.matches()) continue;
            for (Line a : added) {
                Matcher now = PHASE_LINE.matcher(a.text().trim());
                if (isConstraints(a.file()) && now.matches()
                        && PHASES.indexOf(now.group(1)) < PHASES.indexOf(was.group(1))) {
                    findings.add(new Finding("phase-moved-back", r.file(), r.text().strip() + "  ->  " + a.text().strip()));
                }
            }
        }
        var removedRules = removed.stream().filter(l -> isConstraints(l.file()) && ruleKeyOrNull(l.text()) != null).toList();
        var addedRules = added.stream().filter(l -> isConstraints(l.file()) && ruleKeyOrNull(l.text()) != null).toList();
        for (Line r : removedRules) {
            var a = addedRules.stream().filter(x -> ruleKey(x.text()).equals(ruleKey(r.text()))).findFirst();
            if (a.isEmpty()) {
                if (!isException(r.text())) findings.add(new Finding("rule-removed", r.file(), r.text()));
                continue; // dropping an exception tightens: silent
            }
            var before = thresholds(r.text());
            var after = thresholds(a.get().text());
            String verdict = null;
            for (String dir : new String[] {"min", "max", null}) {
                var was = before.stream().filter(x -> java.util.Objects.equals(x.dir(), dir)).toList();
                var now = after.stream().filter(x -> java.util.Objects.equals(x.dir(), dir)).toList();
                for (int i = 0; i < was.size() && verdict == null; i++) {
                    if (i >= now.size()) { verdict = "threshold-removed"; break; }
                    double b = was.get(i).n(), n = now.get(i).n();
                    if (n == b) continue;
                    boolean looser = dir == null || (dir.equals("min") ? n < b : n > b);
                    if (looser) verdict = dir == null ? "threshold-changed" : "threshold-loosened";
                }
            }
            if (verdict != null) findings.add(new Finding(verdict, r.file(), r.text().strip() + "  ->  " + a.get().text().strip()));
            // A table cell naming a phase (C4 "Required from") may only move earlier.
            String[] wasCells = r.text().split("\\|"), nowCells = a.get().text().split("\\|");
            for (int i = 0; i < Math.min(wasCells.length, nowCells.length); i++) {
                int w = PHASES.indexOf(wasCells[i].trim()), n = PHASES.indexOf(nowCells[i].trim());
                if (w >= 0 && n > w) {
                    findings.add(new Finding("requirement-postponed", r.file(), r.text().strip() + "  ->  " + a.get().text().strip()));
                    break;
                }
            }
        }
    }

    // --- C9: whole tree, cheap. ---

    private static void checkXmlFactories(Path root, List<Finding> findings) throws IOException {
        String files = git(false, "-C", root.toString(), "ls-files", "--cached", "--others", "--exclude-standard", "--", "*.java");
        if (files == null) bail("could not list java files");
        for (String f : files.split("\n")) {
            if (f.isBlank() || !f.contains("src/main/java/") || f.contains("/com/teknuro/bridge/xml/")) continue;
            Path p = root.resolve(f);
            if (!Files.isRegularFile(p)) continue;
            var lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                if (XML_FACTORY.matcher(lines.get(i)).find()) {
                    findings.add(new Finding("xml-factory-outside-SecureXml", f + ":" + (i + 1), lines.get(i)));
                }
            }
        }
    }
}
