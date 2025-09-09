import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;


public class WhatsappChatAnalyser {

    static class Message {
        LocalDateTime datetime;
        String dateKey; // YYYY-MM-DD
        String author;
        String text;
        boolean isMedia;
        boolean hasLink;

        Message(LocalDateTime dt, String author, String text) {
            this.datetime = dt;
            this.dateKey = dt.toLocalDate().toString();
            this.author = author == null || author.isEmpty() ? "System" : author;
            this.text = text == null ? "" : text;
            this.isMedia = Pattern.compile("<Media omitted>|image omitted|video omitted|sticker omitted", Pattern.CASE_INSENSITIVE).matcher(this.text).find();
            this.hasLink = Pattern.compile("(https?://|www\\.)\\S+", Pattern.CASE_INSENSITIVE).matcher(this.text).find();
        }
    }

    // Minimal stopwords (english + common Hinglish fillers)
    static final Set<String> STOP = Stream.of(
            "the","be","to","of","and","a","in","that","have","i","it","for","not","on","with","he","as","you","do","at","this","but","by","from","they","we","say",
            "hai","haan","nahi","kya","ka","ki","ke","main","mera","meri","tum","tera","ye","acha","acha","ok","okay","please","plz","thank","thanks","yaar","bas","chalo","bhai","sir"
    ).collect(Collectors.toSet());

    // Regexes for Android and iOS exported lines
    static final Pattern ANDROID_LINE = Pattern.compile("^(\\d{1,2})[\\/\\-.](\\d{1,2})[\\/\\-.](\\d{2,4}),?\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?\\s?(?:am|pm|AM|PM)?)\\s+-\\s+(.*)$");
    static final Pattern IOS_LINE = Pattern.compile("^\\[(\\d{1,2})[\\/\\-.](\\d{1,2})[\\/\\-.](\\d{2,4}),\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?\\s?(?:AM|PM)?)\\]\\s+(.*)$");

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("Usage: java WhatsAppChatAnalyzer path/to/chat.txt [output-dir]");
            return;
        }
        Path in = Paths.get(args[0]);
        Path outDir = args.length > 1 ? Paths.get(args[1]) : Paths.get(".");
        if (!Files.exists(in)) throw new FileNotFoundException("Input file not found: " + in);
        if (!Files.exists(outDir)) Files.createDirectories(outDir);

        List<String> lines = Files.readAllLines(in);
        List<Message> messages = parseWhatsApp(lines);

        if (messages.isEmpty()) {
            System.out.println("No messages parsed. Make sure you exported the chat as a .txt file (without media).");
            return;
        }

        summarizeAndWrite(messages, outDir);
    }

    static List<Message> parseWhatsApp(List<String> lines) {
        boolean dmyAssume = true; // assume day/month/year for many locales (India)
        List<Message> result = new ArrayList<>();
        StringBuilder bufferText = null;
        LocalDateTime bufferDt = null;
        String bufferAuthor = null;

        for (String raw : lines) {
            if (raw == null) continue;
            String line = raw.trim();
            if (line.isEmpty()) continue;

            Matcher m = ANDROID_LINE.matcher(line);
            Matcher m2 = IOS_LINE.matcher(line);
            if (m.find()) {
                // flush previous
                if (bufferDt != null) result.add(new Message(bufferDt, bufferAuthor, bufferText.toString()));

                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                int y = Integer.parseInt(m.group(3));
                String timeStr = m.group(4);
                String rest = m.group(5);

                int day = dmyAssume ? a : b;
                int mon = dmyAssume ? b : a;
                int year = (y < 10a0) ? 2000 + y : y;

                LocalDateTime dt = parseDateTimeParts(day, mon, year, timeStr);
                String author = null;
                String text = rest;
                int colon = rest.indexOf(": ");
                if (colon != -1) {
                    author = rest.substring(0, colon);
                    text = rest.substring(colon + 2);
                }
                bufferDt = dt; bufferAuthor = author; bufferText = new StringBuilder(text);
                continue;
            } else if (m2.find()) {
                if (bufferDt != null) result.add(new Message(bufferDt, bufferAuthor, bufferText.toString()));
                int a = Integer.parseInt(m2.group(1));
                int b = Integer.parseInt(m2.group(2));
                int y = Integer.parseInt(m2.group(3));
                String timeStr = m2.group(4);
                String rest = m2.group(5);
                int day = dmyAssume ? a : b;
                int mon = dmyAssume ? b : a;
                int year = (y < 100) ? 2000 + y : y;
                LocalDateTime dt = parseDateTimeParts(day, mon, year, timeStr);
                String author = null; String text = rest;
                int colon = rest.indexOf(": ");
                if (colon != -1) {
                    author = rest.substring(0, colon);
                    text = rest.substring(colon + 2);
                }
                bufferDt = dt; bufferAuthor = author; bufferText = new StringBuilder(text);
                continue;
            }

            // continuation of previous message
            if (bufferDt != null) {
                bufferText.append("\n").append(line);
            }
        }
        if (bufferDt != null) result.add(new Message(bufferDt, bufferAuthor, bufferText.toString()));
        return result;
    }

    static LocalDateTime parseDateTimeParts(int day, int month, int year, String timeStr) {
        // timeStr examples: "10:15 pm", "22:03", "10:15:30 pm"
        String t = timeStr.trim();
        boolean hasAmPm = t.toLowerCase().contains("am") || t.toLowerCase().contains("pm");
        String clean = t.replaceAll("(?i)[ap]m", "").trim();
        String[] parts = clean.split(":");
        int hour = Integer.parseInt(parts[0]);
        int minute = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
        int second = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
        if (hasAmPm) {
            String ap = t.toLowerCase().contains("pm") ? "pm" : "am";
            if (ap.equals("pm") && hour < 12) hour += 12;
            if (ap.equals("am") && hour == 12) hour = 0;
        }
        return LocalDateTime.of(year, month, day, hour, minute, second);
    }

    static void summarizeAndWrite(List<Message> messages, Path outDir) throws IOException {
        System.out.println("Parsed messages: " + messages.size());

        Map<String, List<Message>> byAuthor = messages.stream().collect(Collectors.groupingBy(m -> m.author));
        Map<String, List<Message>> byDate = messages.stream().collect(Collectors.groupingBy(m -> m.dateKey));

        List<Map.Entry<String, Integer>> authorsRank = byAuthor.entrySet().stream()
                .filter(e -> !e.getKey().equals("System"))
                .map(e -> new AbstractMap.SimpleEntry<>(e.getKey(), e.getValue().size()))
                .sorted((a,b)->b.getValue()-a.getValue())
                .collect(Collectors.toList());

        int mediaCount = (int) messages.stream().filter(m -> m.isMedia).count();
        int linkCount = (int) messages.stream().filter(m -> m.hasLink).count();
        double avgChars = messages.stream().filter(m -> !m.isMedia && !m.author.equals("System")).mapToInt(m -> m.text.length()).average().orElse(0);

        System.out.println("Participants: " + authorsRank.size());
        System.out.println("Top participants:");
        authorsRank.stream().limit(10).forEach(e -> System.out.println("  " + e.getKey() + ": " + e.getValue()));
        System.out.println("Media items: " + mediaCount);
        System.out.println("Messages with links: " + linkCount);
        System.out.println(String.format("Avg chars per text (approx): %.0f", avgChars));

        List<Message> textMessages = messages.stream().filter(m -> !m.isMedia && !m.author.equals("System")).collect(Collectors.toList());

        // hourly activity
        int[] hours = new int[24];
        for (Message m : messages) hours[m.datetime.getHour()]++;
        int activeHour = IntStream.range(0,24).reduce((a,b)-> hours[a]>=hours[b]?a:b).orElse(0);
        System.out.println("Most active hour: " + String.format("%02d:00", activeHour));

        // weekday activity
        int[] weekdays = new int[7];
        for (Message m : messages) weekdays[m.datetime.getDayOfWeek().getValue() % 7]++; // Monday=1..Sunday=7 -> map Sunday=0
        String[] names = {"Sun","Mon","Tue","Wed","Thu","Fri","Sat"};
        System.out.println("Messages by weekday:");
        for (int i=0;i<7;i++) System.out.println("  " + names[i] + ": " + weekdays[i]);

        // top words
        Map<String,Integer> freq = new HashMap<>();
        Pattern wordPat = Pattern.compile("[\\p{L}\\p{N}']+");
        for (Message m : textMessages) {
            String cleaned = m.text.replaceAll("(https?://|www\\.)\\S+", " ").toLowerCase();
            Matcher wm = wordPat.matcher(cleaned);
            while (wm.find()) {
                String w = wm.group();
                if (w.length() < 3) continue;
                if (STOP.contains(w)) continue;
                freq.put(w, freq.getOrDefault(w,0)+1);
            }
        }
        List<Map.Entry<String,Integer>> topWords = freq.entrySet().stream().sorted((a,b)->b.getValue()-a.getValue()).limit(30).collect(Collectors.toList());
        System.out.println("Top words:");
        topWords.forEach(e -> System.out.println("  " + e.getKey() + ": " + e.getValue()));

        // top emoji-ish characters (heuristic: non-ASCII symbol characters)
        Map<String,Integer> emojiFreq = new HashMap<>();
        for (Message m : textMessages) {
            for (int i = 0; i < m.text.length(); ) {
                int cp = m.text.codePointAt(i);
                i += Character.charCount(cp);
                if (isEmoji(cp)) {
                    String em = new String(Character.toChars(cp));
                    emojiFreq.put(em, emojiFreq.getOrDefault(em,0)+1);
                }
            }
        }
        List<Map.Entry<String,Integer>> topEmojis = emojiFreq.entrySet().stream().sorted((a,b)->b.getValue()-a.getValue()).limit(30).collect(Collectors.toList());
        System.out.println("Top emojis:");
        topEmojis.forEach(e -> System.out.println("  " + e.getKey() + " : " + e.getValue()));

        // write CSV of messages
        Path csv = outDir.resolve("whatsapp_messages.csv");
        try (BufferedWriter w = Files.newBufferedWriter(csv)) {
            w.write("datetime,date,author,text,isMedia,hasLink\n");
            for (Message m : messages) {
                String dt = m.datetime.toString();
                String safe = m.text.replace("\"","\"\"").replace('\n',' ');
                w.write(String.format("\"%s\",%s,\"%s\",\"%s\",%b,%b\n", dt, m.dateKey, m.author.replace("\"","\"\""), safe, m.isMedia, m.hasLink));
            }
        }
        System.out.println("Wrote: " + csv.toAbsolutePath());

        // write summary JSON (simple)
        Path json = outDir.resolve("whatsapp_summary.json");
        try (BufferedWriter w = Files.newBufferedWriter(json)) {
            w.write("{\n");
            w.write(String.format("  \"totalMessages\": %d,\n", messages.size()));
            w.write(String.format("  \"participants\": %d,\n", authorsRank.size()));
            w.write(String.format("  \"mediaCount\": %d,\n", mediaCount));
            w.write(String.format("  \"linkCount\": %d,\n", linkCount));
            w.write(String.format("  \"avgCharsPerText\": %.1f,\n", avgChars));
            w.write("  \"topParticipants\": [\n");
            for (int i=0;i<Math.min(10, authorsRank.size());i++) {
                var e = authorsRank.get(i);
                w.write(String.format("    {\"author\": \"%s\", \"messages\": %d}%s\n", e.getKey().replace("\"","\\\""), e.getValue(), i==Math.min(10, authorsRank.size())-1?"":" ,"));
            }
            w.write("  ],\n");
            w.write("  \"topWords\": [\n");
            for (int i=0;i<topWords.size();i++) {
                var e = topWords.get(i);
                w.write(String.format("    {\"word\": \"%s\", \"count\": %d}%s\n", e.getKey().replace("\"","\\\""), e.getValue(), i==topWords.size()-1?"":" ,"));
            }
            w.write("  ]\n");
            w.write("}\n");
        }
        System.out.println("Wrote: " + json.toAbsolutePath());

        System.out.println("Done.");
    }

    static boolean isEmoji(int codePoint) {
        // heuristic ranges commonly used for emojis
        return (codePoint >= 0x1F300 && codePoint <= 0x1F5FF) // Misc Symbols and Pictographs
                || (codePoint >= 0x1F600 && codePoint <= 0x1F64F) // Emoticons
                || (codePoint >= 0x1F680 && codePoint <= 0x1F6FF) // Transport & Map
                || (codePoint >= 0x2600 && codePoint <= 0x26FF) // Misc symbols
                || (codePoint >= 0x2700 && codePoint <= 0x27BF) // Dingbats
                || (codePoint >= 0x1F900 && codePoint <= 0x1F9FF) // Supplemental Symbols
                || (codePoint >= 0x1FA70 && codePoint <= 0x1FAFF) // Symbols & Pictographs Extended-A
                || Character.getType(codePoint) == Character.OTHER_SYMBOL;
    }
}
