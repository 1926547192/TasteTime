package com.tastetime;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MealStore {
    private static final Logger log = LoggerFactory.getLogger(MealStore.class);

    private static final String[] COURSE = {"d01", "d02", "d03", "d04", "d05"};

    private static final String[][] MENU = {
        {"d01", "番茄鸡蛋面", "面食", "12", "7", "2010110020", "家常、汤面"},
        {"d02", "重庆小面", "面食", "14", "6", "2220100210", "麻辣、快餐"},
        {"d03", "兰州牛肉面", "面食", "16", "8", "2102120120", "牛肉、热汤"},
        {"d04", "黄焖鸡米饭", "盖饭", "22", "12", "2212100021", "鸡肉、米饭"},
        {"d05", "轻食沙拉碗", "轻食", "28", "6", "0001201200", "蔬菜、清爽"}
    };

    private static final Map<String, int[]> WEIGHTS = new HashMap<>();
    static {
        WEIGHTS.put("calm",   new int[]{0, 0, 0, 0, 1, 0, 0, 0, 1, 0});
        WEIGHTS.put("happy",   new int[]{0, 0, 0, 0, 0, 0, 1, 0, 0, 2});
        WEIGHTS.put("tired",  new int[]{1, 0, 0, 0, 0, 0, 0, 1, 2, 0});
        WEIGHTS.put("anxious",new int[]{0,-1, 0, 0, 2, 1, 0, 0, 0, 0});
        WEIGHTS.put("low",     new int[]{0, 0, 0, 0, 0, 0, 1, 0, 2, 0});
        WEIGHTS.put("excited",new int[]{0, 0, 2, 0, 0, 0, 0, 0, 0, 1});
        WEIGHTS.put("warm",    new int[]{2, 0, 0, 0, 0, 1, 0, 0, 0, 0});
        WEIGHTS.put("spicy",   new int[]{0, 0, 3, 0, 0, 0, 0, 0, 0, 0});
        WEIGHTS.put("light",   new int[]{0,-2, 0, 0, 1, 0, 0, 0, 0, 0});
        WEIGHTS.put("fresh",   new int[]{0,-1, 0, 0, 2, 0, 0, 0, 0, 0});
        WEIGHTS.put("treat",   new int[]{0, 0, 0, 1, 0, 0, 0, 0, 0, 1});
        WEIGHTS.put("save",    new int[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        WEIGHTS.put("fast",    new int[]{0, 0, 0, 0, 0, 0, 0, 3, 0, 0});
        WEIGHTS.put("meat",    new int[]{0, 0, 0, 3, 0, 0, 0, 0, 0, 0});
        WEIGHTS.put("veg",     new int[]{0, 0, 0, 0, 3, 0, 0, 0, 0, 0});
        WEIGHTS.put("sweet",   new int[]{0, 0, 0, 0, 0, 0, 3, 0, 0, 0});
    }

    private final JdbcTemplate jdbc;

    public MealStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (checkSchema()) {
            List<Dish> menu = loadDishes(true);
            log.info("菜单共 {} 道，{} 到 {}", menu.size(),
                menu.get(0).getName(), menu.get(menu.size() - 1).getName());
        }
    }

    public boolean checkSchema() {
        jdbc.update("CREATE TABLE IF NOT EXISTS dishes ("
            + "id VARCHAR(16) PRIMARY KEY,"
            + "name VARCHAR(80) NOT NULL,"
            + "category VARCHAR(20) NOT NULL,"
            + "price INT NOT NULL,"
            + "minutes INT NOT NULL,"
            + "features VARCHAR(10) NOT NULL,"
            + "tags VARCHAR(80) NOT NULL)");

        jdbc.update("CREATE TABLE IF NOT EXISTS places ("
            + "id VARCHAR(34) PRIMARY KEY,"
            + "name VARCHAR(80) NOT NULL,"
            + "address VARCHAR(80) NOT NULL,"
            + "name_key VARCHAR(80) NOT NULL,"
            + "address_key VARCHAR(80) NOT NULL,"
            + "category VARCHAR(16) NOT NULL,"
            + "price INT,"
            + "version BIGINT NOT NULL DEFAULT 0,"
            + "created_at BIGINT NOT NULL,"
            + "UNIQUE(name_key, address_key))");

        for (String[] col : new String[][]{
            {"dishes", "id"}, {"dishes", "name"}, {"dishes", "category"}, {"dishes", "price"},
            {"dishes", "minutes"}, {"dishes", "features"}, {"dishes", "tags"},
            {"places", "id"}, {"places", "name"}, {"places", "address"},
            {"places", "name_key"}, {"places", "address_key"}, {"places", "category"},
            {"places", "price"}, {"places", "version"}, {"places", "created_at"}}) {
            Long n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE UPPER(TABLE_NAME)=? AND UPPER(COLUMN_NAME)=?",
                Long.class, col[0].toUpperCase(Locale.ROOT), col[1].toUpperCase(Locale.ROOT));
            if (n == null || n == 0) {
                log.error("{} 表缺字段 {}，启动检查终止", col[0], col[1]);
                return false;
            }
        }

        for (String[] d : MENU) {
            Long n = jdbc.queryForObject("SELECT COUNT(*) FROM dishes WHERE id=?", Long.class, d[0]);
            if (n != null && n > 0) continue;
            jdbc.update("INSERT INTO dishes (id,name,category,price,minutes,features,tags) VALUES (?,?,?,?,?,?,?)",
                d[0], d[1], d[2], Integer.parseInt(d[3]), Integer.parseInt(d[4]), d[5], d[6]);
        }
        return true;
    }

    public List<Dish> loadDishes(boolean full) {
        String sql = full
            ? "SELECT id,name,category,price,minutes,features,tags FROM dishes ORDER BY id"
            : "SELECT id,name,category,price,minutes,features,tags FROM dishes WHERE id IN (?,?,?,?,?) ORDER BY id";
        Object[] args = full ? new Object[0] : COURSE;
        return jdbc.query(sql, (rs, i) -> new Dish(
            rs.getString("id"),
            rs.getString("name"),
            rs.getString("category"),
            rs.getInt("price"),
            rs.getInt("minutes"),
            toFeatures(rs.getString("features")),
            new ArrayList<>(Arrays.asList(rs.getString("tags").split("、")))
        ), args);
    }

    private static int[] toFeatures(String s) {
        int[] f = new int[10];
        for (int i = 0; i < s.length() && i < 10; i++) {
            f[i] = s.charAt(i) - '0';
        }
        return f;
    }

    public static int[] loadWeights(String key) {
        int[] w = WEIGHTS.get(key);
        if (w == null) {
            throw new InvalidInputException("option", "无效选项：" + key);
        }
        return w.clone();
    }

    public List<Place> listPlaces() {
        return jdbc.query(
            "SELECT id,name,address,name_key,address_key,category,price,version,created_at FROM places ORDER BY created_at,id",
            (rs, i) -> {
                Place p = new Place();
                p.id = rs.getString("id");
                p.name = rs.getString("name");
                p.address = rs.getString("address");
                p.category = rs.getString("category");
                p.price = (Integer) rs.getObject("price");
                p.version = rs.getLong("version");
                p.createdAt = rs.getLong("created_at");
                return p;
            });
    }

    public Place addPlace(PlaceInput in) {
        return insert(in);
    }

    public Place updatePlace(String id, PlaceInput in) {
        String name = in.getName() == null ? "" : in.getName();
        String address = in.getAddress() == null ? "" : in.getAddress();
        String category = in.getCategory() == null || in.getCategory().isBlank() ? "其他" : in.getCategory();
        int rows = jdbc.update(
            "UPDATE places SET name=?,address=?,name_key=?,address_key=?,category=?,price=?,version=version+1 WHERE id=? AND version=?",
            name, address, normKey(name), normKey(address), category, in.getPrice(), id, in.getVersion());
        if (rows == 0) {
            Long n = jdbc.queryForObject("SELECT COUNT(*) FROM places WHERE id=?", Long.class, id);
            if (n == null || n == 0) throw new EmptyResultDataAccessException(1);
            throw new OptimisticLockingFailureException("版本过期：" + id);
        }
        return find(id);
    }

    public boolean deletePlace(String id, long version) {
        int rows = jdbc.update("DELETE FROM places WHERE id=? AND version=?", id, version);
        if (rows == 1) return true;
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM places WHERE id=?", Long.class, id);
        if (n == null || n == 0) throw new EmptyResultDataAccessException(1);
        throw new OptimisticLockingFailureException("版本过期：" + id);
    }

    @Transactional
    public Report appendPlaces(List<ImportRow> rows) {
        Set<String> known = new HashSet<>();
        for (Place p : listPlaces()) {
            known.add(placeKey(p.getName(), p.getAddress()));
        }
        int added = 0, skipped = 0;
        if (rows != null) {
            for (ImportRow row : rows) {
                PlaceInput in = row.getPlace();
                if (!known.add(placeKey(in.getName(), in.getAddress()))) {
                    skipped++;
                    continue;
                }
                try {
                    insert(in);
                    added++;
                } catch (DuplicateKeyException e) {
                    skipped++;
                }
            }
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM places", Long.class);
        return new Report(added, skipped, total == null ? 0 : total.intValue(), new ArrayList<>());
    }

    private Place insert(PlaceInput in) {
        String id = UUID.randomUUID().toString().replace("-", "");
        String name = in.getName() == null ? "" : in.getName();
        String address = in.getAddress() == null ? "" : in.getAddress();
        String category = in.getCategory() == null || in.getCategory().isBlank() ? "其他" : in.getCategory();
        jdbc.update(
            "INSERT INTO places (id,name,address,name_key,address_key,category,price,version,created_at) VALUES (?,?,?,?,?,?,?,?,?)",
            id, name, address, normKey(name), normKey(address), category, in.getPrice(), 0L, System.currentTimeMillis());
        return find(id);
    }

    private Place find(String id) {
        return jdbc.queryForObject(
            "SELECT id,name,address,name_key,address_key,category,price,version,created_at FROM places WHERE id=?",
            (rs, i) -> {
                Place p = new Place();
                p.id = rs.getString("id");
                p.name = rs.getString("name");
                p.address = rs.getString("address");
                p.category = rs.getString("category");
                p.price = (Integer) rs.getObject("price");
                p.version = rs.getLong("version");
                p.createdAt = rs.getLong("created_at");
                return p;
            }, id);
    }

    static String placeKey(String name, String address) {
        return normKey(name) + "|" + normKey(address);
    }

    static String normKey(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
}

class Health {
    private final boolean ok;
    private final long time;

    Health(boolean ok, long time) {
        this.ok = ok;
        this.time = time;
    }

    boolean isOk() { return ok; }
    long getTime() { return time; }
}

class Dish {
    private final String id;
    private final String name;
    private final String category;
    private final int price;
    private final int minutes;
    private final int[] features;
    private final List<String> tags;

    Dish(String id, String name, String category, int price, int minutes, int[] features, List<String> tags) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.price = price;
        this.minutes = minutes;
        this.features = features;
        this.tags = tags;
    }

    String getId() { return id; }
    String getName() { return name; }
    String getCategory() { return category; }
    int getPrice() { return price; }
    int getMinutes() { return minutes; }
    int[] getFeatures() { return features; }
    List<String> getTags() { return tags; }
}

class MealRequest {
    private Integer budget;
    private Integer temp;
    private String weather;
    private String mood;
    private List<String> feelings;
    private List<Event> events;
    private List<String> excludeIds;

    Integer getBudget() { return budget; }
    void setBudget(Integer budget) { this.budget = budget; }
    Integer getTemp() { return temp; }
    void setTemp(Integer temp) { this.temp = temp; }
    String getWeather() { return weather; }
    void setWeather(String weather) { this.weather = weather; }
    String getMood() { return mood; }
    void setMood(String mood) { this.mood = mood; }
    List<String> getFeelings() { return feelings; }
    void setFeelings(List<String> feelings) { this.feelings = feelings; }
    List<Event> getEvents() { return events; }
    void setEvents(List<Event> events) { this.events = events; }
    List<String> getExcludeIds() { return excludeIds; }
    void setExcludeIds(List<String> excludeIds) { this.excludeIds = excludeIds; }
}

class Parts {
    private final int budget, weather, mood, feeling, history, total;

    Parts(int budget, int weather, int mood, int feeling, int history, int total) {
        this.budget = budget;
        this.weather = weather;
        this.mood = mood;
        this.feeling = feeling;
        this.history = history;
        this.total = total;
    }

    int getBudget() { return budget; }
    int getWeather() { return weather; }
    int getMood() { return mood; }
    int getFeeling() { return feeling; }
    int getHistory() { return history; }
    int getTotal() { return total; }
}

class Pick {
    private final Dish dish;
    private final int score, match;
    private final boolean over;
    private final List<String> reasons;
    private final Parts parts;
    private final String placeName;

    Pick(Dish dish, int score, int match, boolean over, List<String> reasons, Parts parts, String placeName) {
        this.dish = dish;
        this.score = score;
        this.match = match;
        this.over = over;
        this.reasons = reasons;
        this.parts = parts;
        this.placeName = placeName;
    }

    Dish getDish() { return dish; }
    int getScore() { return score; }
    int getMatch() { return match; }
    boolean isOver() { return over; }
    List<String> getReasons() { return reasons; }
    Parts getParts() { return parts; }
    String getPlaceName() { return placeName; }
}

class MealResult {
    private final List<Pick> results;
    private final Summary profile;
    private final boolean reset;

    MealResult(List<Pick> results, Summary profile, boolean reset) {
        this.results = results;
        this.profile = profile;
        this.reset = reset;
    }

    List<Pick> getResults() { return results; }
    Summary getProfile() { return profile; }
    boolean isReset() { return reset; }
}

class Summary {
    private final int count;
    private final List<String> tags;
    private final List<String> categories;

    Summary(int count, List<String> tags, List<String> categories) {
        this.count = count;
        this.tags = tags;
        this.categories = categories;
    }

    int getCount() { return count; }
    List<String> getTags() { return tags; }
    List<String> getCategories() { return categories; }
}

class Event {
    private String dishId;
    private String action;
    private long ts;

    String getDishId() { return dishId; }
    void setDishId(String dishId) { this.dishId = dishId; }
    String getAction() { return action; }
    void setAction(String action) { this.action = action; }
    long getTs() { return ts; }
    void setTs(long ts) { this.ts = ts; }
}

class ApiError {
    private final String error;
    private final String field;

    ApiError(String error, String field) {
        this.error = error;
        this.field = field;
    }

    String getError() { return error; }
    String getField() { return field; }
}

class HistoryInput {
    private List<Event> events;

    List<Event> getEvents() { return events; }
    void setEvents(List<Event> events) { this.events = events; }
}

class Profile {
    private final Set<String> liked;
    private final Set<String> disliked;
    private final Summary summary;

    Profile(Set<String> liked, Set<String> disliked, Summary summary) {
        this.liked = liked;
        this.disliked = disliked;
        this.summary = summary;
    }

    Set<String> getLiked() { return liked; }
    Set<String> getDisliked() { return disliked; }
    Summary getSummary() { return summary; }
}

class Pool {
    private final List<Dish> remaining;
    private final boolean reset;

    Pool(List<Dish> remaining, boolean reset) {
        this.remaining = remaining;
        this.reset = reset;
    }

    List<Dish> getRemaining() { return remaining; }
    boolean isReset() { return reset; }
}

class PlaceInput {
    private String name;
    private String address;
    private String category;
    private Integer price;
    private Long version;

    String getName() { return name; }
    void setName(String name) { this.name = name; }
    String getAddress() { return address; }
    void setAddress(String address) { this.address = address; }
    String getCategory() { return category; }
    void setCategory(String category) { this.category = category; }
    Integer getPrice() { return price; }
    void setPrice(Integer price) { this.price = price; }
    Long getVersion() { return version; }
    void setVersion(Long version) { this.version = version; }
}

class Place {
    String id;
    String name;
    String address;
    String category;
    Integer price;
    Long version;
    Long createdAt;

    String getId() { return id; }
    String getName() { return name; }
    String getAddress() { return address; }
    String getCategory() { return category; }
    Integer getPrice() { return price; }
    Long getVersion() { return version; }
    Long getCreatedAt() { return createdAt; }
}

class ImportText {
    private String format;
    private String text;

    String getFormat() { return format; }
    void setFormat(String format) { this.format = format; }
    String getText() { return text; }
    void setText(String text) { this.text = text; }
}

class RawRow {
    private final int sourceRow;
    private final Map<String, String> values;

    RawRow(int sourceRow, Map<String, String> values) {
        this.sourceRow = sourceRow;
        this.values = values;
    }

    int getSourceRow() { return sourceRow; }
    Map<String, String> getValues() { return values; }
}

class ImportRow {
    private int sourceRow;
    private PlaceInput place;

    ImportRow() {}
    ImportRow(int sourceRow, PlaceInput place) {
        this.sourceRow = sourceRow;
        this.place = place;
    }

    int getSourceRow() { return sourceRow; }
    void setSourceRow(int sourceRow) { this.sourceRow = sourceRow; }
    PlaceInput getPlace() { return place; }
    void setPlace(PlaceInput place) { this.place = place; }
}

class RowError {
    private final int sourceRow;
    private final String error;

    RowError(int sourceRow, String error) {
        this.sourceRow = sourceRow;
        this.error = error;
    }

    int getSourceRow() { return sourceRow; }
    String getError() { return error; }
}

class Preview {
    private final List<ImportRow> rows;
    private final int skipped;
    private final List<RowError> errors;

    Preview(List<ImportRow> rows, int skipped, List<RowError> errors) {
        this.rows = rows;
        this.skipped = skipped;
        this.errors = errors;
    }

    List<ImportRow> getRows() { return rows; }
    int getSkipped() { return skipped; }
    List<RowError> getErrors() { return errors; }
}

class ImportInput {
    private List<ImportRow> places;

    List<ImportRow> getPlaces() { return places; }
    void setPlaces(List<ImportRow> places) { this.places = places; }
}

class Report {
    private final int added, skipped, count;
    private final List<RowError> errors;

    Report(int added, int skipped, int count, List<RowError> errors) {
        this.added = added;
        this.skipped = skipped;
        this.count = count;
        this.errors = errors;
    }

    int getAdded() { return added; }
    int getSkipped() { return skipped; }
    int getCount() { return count; }
    List<RowError> getErrors() { return errors; }
}