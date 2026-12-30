package com.tastetime;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MealScore {
    private static final int HEAT = 0;
    private static final int VEGETABLE = 4;
    private static final int SOUP = 5;

    private static final Set<String> WEATHER_VALUES =
            Set.of("clear", "cloudy", "rain", "snow");
    private static final Set<String> MOOD_VALUES =
            Set.of("calm", "happy", "tired", "anxious", "low", "excited");
    private static final Set<String> FEELING_VALUES = Set.of(
            "warm", "spicy", "light", "fresh", "treat",
            "save", "fast", "meat", "veg", "sweet");
    private static final Set<String> KNOWN_CATEGORIES = Set.of(
            "面食", "盖饭", "轻食", "早餐", "小吃", "米粉",
            "火锅", "日料", "韩式", "川湘", "西餐", "快餐", "其他");

    public static List<Dish> filterByBudget(List<Dish> menu, int budget) {
        List<Dish> result = new ArrayList<>();
        if (menu == null) {
            return result;
        }
        for (Dish dish : menu) {
            if (dish != null && dish.getPrice() <= budget) {
                result.add(dish);
            }
        }
        return result;
    }

    public static MealRequest validateConditions(MealRequest input) {
        if (input == null) {
            throw new InvalidInputException("", "缺少选餐条件");
        }

        Integer budget = input.getBudget();
        if (budget == null) {
            throw new InvalidInputException("budget", "请输入预算");
        }
        if (budget < 8 || budget > 60) {
            throw new InvalidInputException("budget", "预算必须在 8 至 60 元之间");
        }

        Integer temp = input.getTemp();
        if (temp == null) {
            temp = 22;
        }
        // 实时天气允许 -90 至 60 ℃；手动输入的 -5 至 40 ℃ 由前端限制。
        if (temp < -90 || temp > 60) {
            throw new InvalidInputException("temp", "温度必须在 -90 至 60 ℃之间");
        }

        String weather = input.getWeather();
        if (weather == null || weather.isBlank()) {
            weather = "cloudy";
        }
        if (!WEATHER_VALUES.contains(weather)) {
            throw new InvalidInputException("weather", "天气编号无效");
        }

        String mood = input.getMood();
        if (mood == null || mood.isBlank()) {
            mood = "calm";
        }
        if (!MOOD_VALUES.contains(mood)) {
            throw new InvalidInputException("mood", "心情编号无效");
        }

        List<String> cleanedFeelings = new ArrayList<>();
        if (input.getFeelings() != null) {
            for (String feeling : input.getFeelings()) {
                if (feeling == null || !FEELING_VALUES.contains(feeling)) {
                    throw new InvalidInputException("feelings", "感受编号无效");
                }
                if (!cleanedFeelings.contains(feeling)) {
                    cleanedFeelings.add(feeling);
                }
            }
        }

        List<Event> events = input.getEvents();
        if (events == null) {
            events = new ArrayList<>();
        } else {
            events = new ArrayList<>(events);
        }
        List<String> excludeIds = input.getExcludeIds();
        if (excludeIds == null) {
            excludeIds = new ArrayList<>();
        } else {
            excludeIds = new ArrayList<>(excludeIds);
        }

        MealRequest result = new MealRequest();
        result.setBudget(budget);
        result.setTemp(temp);
        result.setWeather(weather);
        result.setMood(mood);
        result.setFeelings(cleanedFeelings);
        result.setEvents(events);
        result.setExcludeIds(excludeIds);
        return result;
    }

    public static int budgetScore(int price, int budget) {
        if (price <= budget) {
            int score = 4;
            if (price * 10 <= budget * 7) {
                score++;
            }
            return score;
        }
        return -Math.min(price - budget, 10);
    }

    public static int weatherScore(Dish dish, int temp, String weather) {
        int score = 0;
        if (temp <= 14) {
            score += feature(dish, HEAT);
        }
        if (temp >= 28) {
            score += feature(dish, VEGETABLE);
            score -= feature(dish, HEAT);
        }
        if ("rain".equals(weather) || "snow".equals(weather)) {
            score += feature(dish, SOUP);
        }
        return score;
    }

    public static int preferenceScore(Dish dish, String key) {
        int[] weights = MealStore.loadWeights(key);
        int[] features = dish.getFeatures();
        int score = 0;
        if (features != null) {
            for (int i = 0; i < weights.length && i < features.length; i++) {
                score += features[i] * weights[i];
            }
        }
        if ("treat".equals(key)) {
            score += dish.getPrice() / 10;
        }
        if ("save".equals(key)) {
            score += 6 - dish.getPrice() / 10;
        }
        return score;
    }

    public static Parts scoreDish(Dish dish, MealRequest input, int history) {
        if (input == null) {
            throw new InvalidInputException("", "缺少选餐条件");
        }
        Integer budget = input.getBudget();
        if (budget == null) {
            throw new InvalidInputException("budget", "请输入预算");
        }

        int temp = input.getTemp() == null ? 22 : input.getTemp();
        String weather = input.getWeather() == null || input.getWeather().isBlank()
                ? "cloudy" : input.getWeather();
        String mood = input.getMood() == null || input.getMood().isBlank()
                ? "calm" : input.getMood();

        int budgetPart = budgetScore(dish.getPrice(), budget);
        int weatherPart = weatherScore(dish, temp, weather);
        int moodPart = preferenceScore(dish, mood);

        int feelingPart = 0;
        if (input.getFeelings() != null) {
            Set<String> seen = new HashSet<>();
            for (String feeling : input.getFeelings()) {
                if (feeling != null && seen.add(feeling)) {
                    feelingPart += preferenceScore(dish, feeling);
                }
            }
        }

        int total = budgetPart + weatherPart + moodPart + feelingPart + history;
        return new Parts(budgetPart, weatherPart, moodPart, feelingPart, history, total);
    }

    public static List<String> buildReasons(Dish dish, MealRequest input, Parts parts) {
        List<String> reasons = new ArrayList<>();
        int price = dish.getPrice();
        Integer budgetValue = input.getBudget();
        if (budgetValue == null) {
            throw new InvalidInputException("budget", "请输入预算");
        }
        int budget = budgetValue;

        if (price > budget) {
            reasons.add("价格 " + price + " 元，超出预算 " + (price - budget) + " 元");
        } else {
            reasons.add("价格 " + price + " 元，在预算内，还剩 " + (budget - price) + " 元");
        }

        int[] scores = {parts.getWeather(), parts.getMood(), parts.getFeeling(), parts.getHistory()};
        String[] labels = {"天气加分 ", "心情加分 ", "感受加分 ", "历史加分 "};

        int first = -1;
        int second = -1;
        for (int i = 0; i < scores.length; i++) {
            if (scores[i] <= 0) {
                continue;
            }
            if (first < 0 || scores[i] > scores[first]) {
                second = first;
                first = i;
            } else if (second < 0 || scores[i] > scores[second]) {
                second = i;
            }
        }

        if (first >= 0) {
            reasons.add(labels[first] + scores[first] + " 分");
        }
        if (second >= 0) {
            reasons.add(labels[second] + scores[second] + " 分");
        }
        return reasons;
    }

    public static PlaceInput validatePlace(PlaceInput input) {
        if (input == null) {
            throw new InvalidInputException("", "缺少店铺资料");
        }

        String name = input.getName();
        if (name == null || name.isBlank()) {
            throw new InvalidInputException("name", "店名不能为空");
        }
        if (name.length() > 80) {
            throw new InvalidInputException("name", "店名最多 80 个字符");
        }

        String address = input.getAddress() == null ? "" : input.getAddress();
        if (address.length() > 80) {
            throw new InvalidInputException("address", "地址最多 80 个字符");
        }

        String category = input.getCategory() == null ? "" : input.getCategory().trim();
        if (!KNOWN_CATEGORIES.contains(category)) {
            category = "其他";
        }

        String note = input.getNote() == null ? "" : input.getNote();
        if (note.length() > 120) {
            throw new InvalidInputException("note", "备注最多 120 个字符");
        }

        Integer price = input.getPrice();
        if (price != null && (price < 0 || price > 500)) {
            throw new InvalidInputException("price", "人均需在 0 至 500 元之间");
        }

        Double lat = input.getLat();
        Double lng = input.getLng();
        if ((lat == null) != (lng == null)) {
            throw new InvalidInputException(lat == null ? "lat" : "lng", "纬度和经度必须同时填写");
        }
        if (lat != null) {
            if (!Double.isFinite(lat) || lat < -90 || lat > 90) {
                throw new InvalidInputException("lat", "纬度需在 -90 至 90 之间");
            }
            if (!Double.isFinite(lng) || lng < -180 || lng > 180) {
                throw new InvalidInputException("lng", "经度需在 -180 至 180 之间");
            }
        }

        Integer distance = input.getDistance();
        if (distance != null && (distance < 0 || distance > 50000)) {
            throw new InvalidInputException("distance", "手填距离需在 0 至 50000 米之间");
        }

        String image = input.getImage();
        if (image != null && image.isBlank()) {
            image = null;
        }
        if (image != null && input.isRemoveImage()) {
            throw new InvalidInputException("image", "不能同时更换和清除图片");
        }

        Long version = input.getVersion();
        if (version != null && version < 0) {
            throw new InvalidInputException("version", "版本号不能为负数");
        }

        PlaceInput result = new PlaceInput();
        result.setName(name);
        result.setAddress(address);
        result.setCategory(category);
        result.setNote(note);
        result.setPrice(price);
        result.setLat(lat);
        result.setLng(lng);
        result.setDistance(distance);
        result.setImage(image);
        result.setRemoveImage(input.isRemoveImage());
        result.setVersion(version);
        return result;
    }

    public static NearItem resolveDistance(Point origin, Place place) {
        if (place == null) {
            throw new InvalidInputException("place", "缺少店铺资料");
        }

        Double meters;
        String source;
        if (origin != null && place.getLat() != null && place.getLng() != null) {
            Point target = new Point();
            target.setLat(place.getLat());
            target.setLng(place.getLng());
            target.setSystem("WGS84");
            meters = MealRank.distanceMeters(origin, target);
            source = "gps";
        } else if (place.getDistance() != null) {
            meters = place.getDistance().doubleValue();
            source = "manual";
        } else {
            meters = null;
            source = "none";
        }

        NearItem item = new NearItem();
        item.setPlace(place);
        item.setMeters(meters);
        item.setSource(source);
        item.setAdvice(travelAdvice(meters, source));
        return item;
    }

    public static String travelAdvice(Double meters, String source) {
        if (meters == null || !Double.isFinite(meters) || meters < 0
                || source == null || "none".equals(source)) {
            return "距离未知";
        }
        if (meters == 0) {
            return "同一位置";
        }

        int walkMinutes = Math.max(1, (int) Math.round(meters / 80.0));
        int rideMinutes = Math.max(1, (int) Math.round(meters / 250.0));
        long roundedMeters = Math.round(meters);
        String distanceText = ("manual".equals(source) ? "约 " : "") + roundedMeters + " 米";

        String level;
        if (meters <= 120) {
            level = "很近";
        } else if (meters <= 600) {
            level = "建议步行";
        } else if (meters <= 1500) {
            level = "建议骑行";
        } else if (meters <= 3500) {
            level = "稍远";
        } else {
            level = "专程前往";
        }
        return distanceText + "，" + level
                + "（步行约 " + walkMinutes + " 分钟，骑行约 " + rideMinutes + " 分钟）";
    }

    public static List<RawRow> parseCsv(String text) {
        if (text == null) {
            throw new InvalidInputException("text", "CSV 内容为空");
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }

        List<List<String>> records = new ArrayList<>();
        List<String> record = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"' && field.length() == 0) {
                inQuotes = true;
            } else if (c == ',') {
                record.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                record.add(field.toString());
                field.setLength(0);
                addRecord(records, record);
                record = new ArrayList<>();
            } else {
                field.append(c);
            }
        }

        if (inQuotes) {
            throw new InvalidInputException("text", "CSV 引号未闭合");
        }
        if (!record.isEmpty() || field.length() > 0) {
            record.add(field.toString());
            addRecord(records, record);
        }
        if (records.isEmpty()) {
            throw new InvalidInputException("text", "CSV 缺少表头");
        }

        List<String> header = records.get(0);
        List<RawRow> result = new ArrayList<>();
        for (int r = 1; r < records.size(); r++) {
            List<String> data = records.get(r);
            Map<String, String> values = new LinkedHashMap<>();
            for (int c = 0; c < header.size(); c++) {
                String key = header.get(c).trim();
                if (key.isEmpty()) {
                    continue;
                }
                values.put(key, c < data.size() ? data.get(c) : "");
            }
            result.add(new RawRow(r, values));
        }
        return result;
    }

    public static ImportRow normalizeRow(RawRow row) {
        if (row == null || row.getValues() == null) {
            throw new InvalidInputException("", "缺少导入行");
        }

        Map<String, String> values = row.getValues();
        String name = textValue(values, "店名", "名称", "name");
        String category = textValue(values, "品类", "分类", "category");
        Integer price = integerValue(values, "price", "价格", "人均", "price");
        String address = textValue(values, "地址", "address");
        String note = textValue(values, "备注", "note");
        Double lat = doubleValue(values, "lat", "纬度", "lat");
        Double lng = doubleValue(values, "lng", "经度", "lng", "lon");
        Integer distance = integerValue(values, "distance", "距离", "distance");

        PlaceInput input = new PlaceInput();
        input.setName(name);
        input.setCategory(category);
        input.setPrice(price);
        input.setAddress(address);
        input.setNote(note);
        input.setLat(lat);
        input.setLng(lng);
        input.setDistance(distance);
        input.setRemoveImage(false);

        PlaceInput place = validatePlace(input);
        return new ImportRow(row.getSourceRow(), place);
    }

    private static int feature(Dish dish, int index) {
        int[] features = dish.getFeatures();
        if (features == null || index < 0 || index >= features.length) {
            return 0;
        }
        return features[index];
    }

    private static void addRecord(List<List<String>> records, List<String> record) {
        if (record.size() == 1 && record.get(0).isEmpty()) {
            return;
        }
        records.add(record);
    }

    private static String lookup(Map<String, String> values, String... aliases) {
        for (String alias : aliases) {
            String target = alias.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> entry : values.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                String key = entry.getKey().trim().toLowerCase(Locale.ROOT);
                if (key.equals(target)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    private static String textValue(Map<String, String> values, String... aliases) {
        String value = lookup(values, aliases);
        if (value == null) {
            return null;
        }
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    private static Integer integerValue(Map<String, String> values, String field,
                                        String label, String... aliases) {
        String value = lookup(values, aliases);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new InvalidInputException(field, label + "必须是整数");
        }
    }

    private static Double doubleValue(Map<String, String> values, String field,
                                      String label, String... aliases) {
        String value = lookup(values, aliases);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw new InvalidInputException(field, label + "必须是数字");
        }
    }
}
