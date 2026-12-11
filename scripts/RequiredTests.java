// RequiredTests: CONSTRAINTS.md C3 + C4.
// Reads every **/target/{surefire,failsafe}-reports/TEST-*.xml produced by `./mvnw verify` and fails when
//   C3: any test failed, errored or did not run (skipped), or
//   C4: a category due in the current phase ran fewer test cases than its minimum.
// The phase and the minimums are read from CONSTRAINTS.md ("Current phase:" line and the C4 table),
// so CONSTRAINTS.md stays the single source of the numbers.
//
// Usage: java scripts/RequiredTests.java            (run from anywhere inside the repo, after verify)
// Exit:  0 ok, 1 violation, 2 could not run (no reports, unreadable report, C4 table unreadable).

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

public class RequiredTests {

    /** Phases in order. Index = rank. */
    static final List<String> PHASES = List.of("slice", "mvp");

    record Category(String name, List<String> suffixes, int min, String source) {}

    public static void main(String[] args) throws Exception {
        Path root = repoRoot();
        int operations = countOperations(root);
        String phase = currentPhase(root);
        List<Category> categories = dueCategories(root, phase, operations);

        List<Path> reports;
        try (Stream<Path> walk = Files.walk(root)) {
            reports = walk.filter(p -> root.relativize(p).toString()
                            .matches("(?!\\.git/).*target/(surefire|failsafe)-reports/TEST-[^/]+\\.xml"))
                    .toList();
        }
        if (reports.isEmpty()) bail("no Surefire/Failsafe reports under */target/ (run ./mvnw -B verify first)");

        var executed = new LinkedHashMap<String, Integer>();
        for (var c : categories) executed.put(c.name(), 0);
        var problems = new ArrayList<String>();
        int total = 0;

        var dbf = DocumentBuilderFactory.newInstance();
        // Practise what SPEC 7.1 preaches, even for our own reports.
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);

        for (Path report : reports) {
            org.w3c.dom.Document doc;
            try {
                doc = dbf.newDocumentBuilder().parse(report.toFile());
            } catch (Exception e) {
                bail("unreadable report " + root.relativize(report) + ": " + e.getClass().getSimpleName());
                return;
            }
            var cases = doc.getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength(); i++) {
                var tc = (Element) cases.item(i);
                String cls = tc.getAttribute("classname");
                String name = cls + "#" + tc.getAttribute("name");
                if (has(tc, "failure") || has(tc, "error")) { problems.add("C3 failed: " + name); continue; }
                if (has(tc, "skipped")) { problems.add("C3 did not run (skipped/disabled/assumption): " + name); continue; }
                total++;
                String simple = cls.substring(cls.lastIndexOf('.') + 1).replaceAll("\\$.*", "");
                for (var c : categories) {
                    if (c.suffixes().stream().anyMatch(simple::endsWith)) executed.merge(c.name(), 1, Integer::sum);
                }
            }
        }

        System.out.printf("required-tests: phase %s, %d reports, %d executed test cases%n", phase, reports.size(), total);
        for (var c : categories) {
            int n = executed.get(c.name());
            boolean ok = n >= c.min();
            System.out.printf("  %-40s %3d / min %-3d %s  (%s)%n", c.name(), n, c.min(), ok ? "ok" : "MISSING", c.source());
            if (!ok) problems.add("C4 " + c.name() + ": " + n + " executed, minimum " + c.min() + " in phase " + phase);
        }

        if (problems.isEmpty()) {
            System.out.println("required-tests: ok");
            System.exit(0);
        }
        System.err.println("required-tests: " + problems.size() + " violation(s):");
        problems.forEach(p -> System.err.println("  " + p));
        System.exit(1);
    }

    /** "Current phase: <name>" in CONSTRAINTS.md. Missing means the strictest phase. */
    static String currentPhase(Path root) throws IOException {
        Matcher m = Pattern.compile("(?m)^Current phase:\\s*(\\S+)\\s*$").matcher(Files.readString(constraints(root)));
        if (!m.find()) return PHASES.getLast();
        String phase = m.group(1);
        if (!PHASES.contains(phase)) bail("unknown phase '" + phase + "' in CONSTRAINTS.md (expected " + PHASES + ")");
        return phase;
    }

    /**
     * Parses the "### C4" table: | `Suffix` [+ `Suffix`] | Required from | Min (slice) | Min (mvp) | Source |.
     * A min cell is "—" (not due), "<n> ..." or "<n> per operation ...".
     */
    static List<Category> dueCategories(Path root, String phase, int operations) throws IOException {
        var lines = Files.readAllLines(constraints(root));
        int start = -1;
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).startsWith("### C4")) { start = i; break; }
        if (start < 0) bail("no '### C4' section in CONSTRAINTS.md");

        var header = (List<String>) null;
        var out = new ArrayList<Category>();
        var backticked = Pattern.compile("`([^`]+)`");
        var number = Pattern.compile("^(\\d+)\\b(\\s+per operation)?");
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.startsWith("#") || line.equals("---")) break;
            if (!line.startsWith("|")) continue;
            var cells = Arrays.stream(line.substring(1, line.length() - (line.endsWith("|") ? 1 : 0)).split("\\|"))
                    .map(String::trim).toList();
            if (header == null) { header = cells; continue; }
            if (cells.getFirst().startsWith("-")) continue; // separator row

            int fromCol = header.indexOf("Required from");
            int minCol = header.indexOf("Min (" + phase + ")");
            if (fromCol < 0 || minCol < 0) bail("C4 table needs 'Required from' and 'Min (" + phase + ")' columns");
            String from = cells.get(fromCol);
            if (!PHASES.contains(from)) bail("C4 row '" + cells.getFirst() + "': unknown phase '" + from + "'");
            if (PHASES.indexOf(from) > PHASES.indexOf(phase)) continue; // not due yet

            var suffixes = new ArrayList<String>();
            Matcher b = backticked.matcher(cells.getFirst());
            while (b.find()) suffixes.add(b.group(1));
            if (suffixes.isEmpty()) bail("C4 row '" + cells.getFirst() + "' names no `Suffix`");

            Matcher n = number.matcher(cells.get(minCol));
            if (!n.find()) bail("C4 row '" + cells.getFirst() + "' is due in phase " + phase + " but has no number in Min (" + phase + ")");
            int min = Integer.parseInt(n.group(1));
            String source = cells.getLast();
            if (n.group(2) != null) {
                min = Math.max(min, min * operations);
                source += ", " + n.group(1) + " per operation (" + operations + " ops)";
            }
            out.add(new Category(String.join(" + ", suffixes), suffixes, min, source));
        }
        if (out.isEmpty()) bail("C4 table in CONSTRAINTS.md has no rows due in phase " + phase);
        return out;
    }

    private static Path constraints(Path root) {
        Path p = root.resolve("CONSTRAINTS.md");
        if (!Files.isRegularFile(p)) bail("no CONSTRAINTS.md at repo root");
        return p;
    }

    private static boolean has(Element tc, String child) {
        return tc.getElementsByTagName(child).getLength() > 0;
    }

    // ponytail: line-based count of `soapOperation:` keys; switch to a YAML parser if the manifest gets nested ops.
    private static int countOperations(Path root) throws IOException {
        Path connectors = root.resolve("connectors");
        if (!Files.isDirectory(connectors)) return 0;
        var key = Pattern.compile("^\\s*soapOperation\\s*:");
        int n = 0;
        try (Stream<Path> walk = Files.walk(connectors)) {
            for (Path p : walk.filter(p -> p.getFileName().toString().equals("connector.yaml") && p.toString().contains("src/main/resources")).toList()) {
                for (String line : Files.readAllLines(p)) if (key.matcher(line).find()) n++;
            }
        }
        return n;
    }

    private static Path repoRoot() throws Exception {
        var p = new ProcessBuilder("git", "rev-parse", "--show-toplevel").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String out = new String(p.getInputStream().readAllBytes()).trim();
        if (p.waitFor() != 0 || out.isEmpty()) bail("not inside a git work tree");
        return Path.of(out);
    }

    private static void bail(String msg) {
        System.err.println("required-tests: " + msg);
        System.exit(2);
    }
}
