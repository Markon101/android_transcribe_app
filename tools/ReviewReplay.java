// Replays local JSONL hypotheses with the Kotlin dictionary packaged in the APK.
// Only aggregate counts are printed. No audio, network or inference required.
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

public class ReviewReplay {
    static List<JSONObject> lines(Path path) throws Exception {
        List<JSONObject> items = new ArrayList<>();
        for (String row : Files.readAllLines(path)) items.add(new JSONObject(row));
        return items;
    }
    public static void main(String[] args) throws Exception {
        Path dir=Paths.get(args[0]);
        JSONArray terms = new JSONArray(new String(Files.readAllBytes(dir.resolve("drugs/glossary.json")), "UTF-8"));
        List<String> vocab = new ArrayList<>();
        for (int i=0; i<terms.length(); ++i) vocab.add(terms.getString(i));
        Class<?> cls = Class.forName("dev.notune.transcribe.dictation.PersonalDictionary");
        Object dict = cls.getField("INSTANCE").get(null);
        java.lang.reflect.Method method = cls.getMethod("review", String.class, String.class);
        for (String suite : new String[]{"drugs","replicate","names"}) {
            Map<String,String> targets = new HashMap<>();
            for (JSONObject item : lines(dir.resolve(suite+"/manifest.jsonl"))) {
                targets.put(item.getString("id"),suite.equals("names") ? "" : item.getJSONArray("terms").getString(0));
            }
            int exact=0, correct=0, wrong=0, withheld=0, skipped=0;
            for (JSONObject result : lines(dir.resolve(suite+"-m4/results.jsonl"))) {
                String text = result.getString("text");
                String target = targets.remove(result.getString("id"));
                if (target==null || !result.getString("status").equals("ok")) throw new AssertionError();
                Object review=method.invoke(dict,text,String.join("\n",vocab));
                boolean present=!target.isEmpty() && Pattern.compile("(?i)(?<!\\w)"+Pattern.quote(target)+"(?!\\w)").matcher(text).find();
                if (review!=null) {
                    String spelling=(String) review.getClass().getMethod("getSpelling").invoke(review);
                    String unchanged=(String) review.getClass().getMethod("resolve",boolean.class).invoke(review,false);
                    if (!text.equals(unchanged)) throw new AssertionError();
                    if (target.equals(spelling) && !present) ++correct; else ++wrong;
                } else if (present) ++exact; else ++skipped;
                if (!target.isEmpty()) {
                    List<String> other=new ArrayList<>(vocab);
                    if (!other.remove(target)) throw new AssertionError();
                    if (method.invoke(dict,text,String.join("\n",other))!=null) ++withheld;
                }
            }
            if (!targets.isEmpty()) throw new AssertionError();
            System.out.printf("%s exact=%d correct=%d wrong=%d noOffer=%d offersWithoutTarget=%d%n",
                suite,exact,correct,wrong,skipped,withheld);
        }
    }
}
