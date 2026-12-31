package com.tastetime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

@SpringBootApplication
public class TasteTimeApplication {

    public static void main(String[] args) {
        SpringApplication.run(TasteTimeApplication.class, args);
    }

    @JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
    private abstract static class ApiFields {}

    @Bean
    public JsonMapperBuilderCustomizer checkInteger() {
        return new JsonMapperBuilderCustomizer() {
            @Override
            public void customize(JsonMapper.Builder builder) {
                builder.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
                builder.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
                builder.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                Class<?>[] types = {Health.class, Dish.class, MealRequest.class, Event.class,
                        HistoryInput.class, Summary.class, MealResult.class, Pick.class, Parts.class,
                        Place.class, PlaceInput.class, ApiError.class, ImportText.class,
                        ImportInput.class, ImportRow.class, RowError.class, Preview.class, Report.class};
                for(Class<?> type : types) {
                    builder.addMixIn(type, ApiFields.class);
                }
            }
        };
    }
}

class InvalidInputException extends IllegalArgumentException {
    private final String field;

    public InvalidInputException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return this.field;
    }
}

@RestController
@RestControllerAdvice
class MealController {
    private static final int MAX_ROWS = 200;
    private static final Logger log = LoggerFactory.getLogger(MealController.class);
    private final MealStore store;

    public MealController(MealStore store) {
        this.store = store;
    }

    @GetMapping("/api/health")
    public Health checkHealth() {
        return new Health(true, System.currentTimeMillis());
    }

    @PostMapping("/api/recommend")
    public MealResult recommend(@RequestBody MealRequest input) {
        MealRequest request = MealScore.validateConditions(input);
        List<Dish> menu = store.loadDishes(false);
        List<Place> places = store.listPlaces();

        Profile profile = MealRank.buildProfile(request.getEvents(), menu);
        Pool pool = MealRank.excludeShown(menu, request.getExcludeIds());
        List<Pick> candidates = new ArrayList<>();

        for(Dish dish : pool.getRemaining()) {
            int history = MealRank.historyScore(dish, profile);
            Parts parts = MealScore.scoreDish(dish, request, history);
            int score = parts.getTotal();
            int match = MealRank.toMatch(score);
            boolean over = dish.getPrice() > request.getBudget();
            List<String> reasons = MealScore.buildReasons(dish, request, parts);

            String placeName = null;
            List<Place> same = MealRank.sameCategory(dish, places);
            if(!same.isEmpty()) {
                placeName = same.get(0).getName();
            }
            candidates.add(new Pick(dish, score, match, over, reasons, parts, placeName));
        }

        List<Pick> results = MealRank.pickTopThree(candidates, false);
        return new MealResult(results, profile.getSummary(), pool.isReset());
    }

    @PostMapping("/api/profile")
    public Summary summarize(@RequestBody HistoryInput input) {
        List<Event> events = input.getEvents();
        if(events == null) {
            events = Collections.emptyList();
        }
        Profile profile = MealRank.buildProfile(events, store.loadDishes(false));
        return profile.getSummary();
    }

    @GetMapping("/api/places")
    public List<Place> list() {
        return store.listPlaces();
    }

    @PostMapping("/api/places")
    public ResponseEntity<Place> create(@RequestBody PlaceInput input) {
        PlaceInput place = MealScore.validatePlace(input);
        return ResponseEntity.status(HttpStatus.CREATED).body(store.addPlace(place));
    }

    @PutMapping("/api/places")
    public Place change(@RequestParam("id") String id, @RequestBody PlaceInput input) {
        checkIdAndVersion(id, input.getVersion());
        PlaceInput place = MealScore.validatePlace(input);
        return store.updatePlace(id, place);
    }

    @DeleteMapping("/api/places")
    public boolean remove(@RequestParam("id") String id, @RequestParam("version") long version) {
        checkIdAndVersion(id, version);
        return store.deletePlace(id, version);
    }

    private void checkIdAndVersion(String id, Long version) {
        if(id.isBlank() || id.length() > 34) {
            throw new InvalidInputException("id", "店铺编号无效");
        }
        if(version == null || version < 0) {
            throw new InvalidInputException("version", "请提供非负整数版本号");
        }
    }

    @PostMapping("/api/places/preview")
    public Preview previewImport(@RequestBody ImportText input) {
        if(input == null) {
            throw new InvalidInputException("text", "请输入店铺清单");
        }
        if(!"csv".equals(input.getFormat())) {
            throw new InvalidInputException("format", "只支持 csv 格式");
        }
        if(input.getText() == null || input.getText().isBlank()) {
            throw new InvalidInputException("text", "请输入店铺清单");
        }

        List<RawRow> rawRows = MealScore.parseCsv(input.getText());
        checkRowCount(rawRows.size());
        List<ImportRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        for(RawRow row : rawRows) {
            try {
                rows.add(MealScore.normalizeRow(row));
            }catch(InvalidInputException e) {
                errors.add(new RowError(row.getSourceRow(), e.getMessage()));
            }
        }

        List<ImportRow> added = MealRank.deduplicate(store.listPlaces(), rows);
        return new Preview(rows, rows.size() - added.size(), errors);
    }

    @PostMapping("/api/places/bulk")
    public Report commitImport(@RequestBody ImportInput input) {
        if(input == null) {
            throw new InvalidInputException("places", "请提交预览中的合法记录");
        }
        List<ImportRow> places = input.getPlaces();
        if(places == null) {
            throw new InvalidInputException("places", "请提交预览中的合法记录");
        }
        checkRowCount(places.size());

        HashSet<Integer> numbers = new HashSet<>();
        List<ImportRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        for(ImportRow row : places) {
            if(row == null || row.getSourceRow() < 1 || row.getSourceRow() > MAX_ROWS) {
                throw new InvalidInputException("sourceRow", "原记录序号应在 1 到 " + MAX_ROWS + " 之间");
            }
            int sourceRow = row.getSourceRow();
            if(!numbers.add(sourceRow)) {
                throw new InvalidInputException("sourceRow", "原记录序号重复：" + sourceRow);
            }

            try {
                if(row.getPlace() == null) {
                    throw new InvalidInputException("place", "缺少店铺资料");
                }
                PlaceInput place = MealScore.validatePlace(row.getPlace());
                rows.add(new ImportRow(sourceRow, place));
            }catch(InvalidInputException e) {
                errors.add(new RowError(sourceRow, e.getMessage()));
            }
        }

        Report report = store.appendPlaces(rows);
        errors.addAll(report.getErrors());
        return new Report(report.getAdded(), report.getSkipped(), report.getCount(), errors);
    }

    private void checkRowCount(int size) {
        if(size > MAX_ROWS) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);
        }
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleError(Exception cause) {
        if(cause instanceof InvalidInputException e) {
            return ResponseEntity.badRequest().body(new ApiError(e.getMessage(), e.getField()));
        }
        if(cause instanceof HttpMessageNotReadableException e) {
            String field = "";
            if(e.getCause() instanceof JacksonException json) {
                for(JacksonException.Reference ref : json.getPath()) {
                    if(ref.getPropertyName() != null) {
                        field = ref.getPropertyName();
                    }
                }
            }
            return ResponseEntity.badRequest().body(new ApiError("请检查 JSON 格式及字段类型，整数不能带小数", field));
        }
        if(cause instanceof MissingServletRequestParameterException e) {
            return ResponseEntity.badRequest().body(new ApiError("缺少地址参数", e.getParameterName()));
        }
        if(cause instanceof MethodArgumentTypeMismatchException e) {
            return ResponseEntity.badRequest().body(new ApiError("地址参数格式错误", e.getName()));
        }
        if(cause instanceof DuplicateKeyException) {
            return ResponseEntity.status(409).body(new ApiError("同名同址的店铺已存在", "name"));
        }
        if(cause instanceof OptimisticLockingFailureException) {
            return ResponseEntity.status(409).body(new ApiError("店铺已被修改，请刷新后核对", "version"));
        }
        if(cause instanceof EmptyResultDataAccessException) {
            return ResponseEntity.status(404).body(new ApiError("店铺不存在，请返回列表", "id"));
        }

        if(cause instanceof ErrorResponse error && error.getStatusCode().is4xxClientError()) {
            int status = error.getStatusCode().value();
            String message = "请求参数有误";
            if(status == 404) {
                message = "请求的地址或记录不存在";
            }else if(status == 405) {
                message = "请求方式不正确";
            }else if(status == 409) {
                message = "店铺数据冲突，请刷新后核对";
            }else if(status == 413) {
                message = "一次最多导入 " + MAX_ROWS + " 条记录";
            }else if(status == 415) {
                message = "请使用 application/json 提交数据";
            }
            return ResponseEntity.status(status).headers(error.getHeaders()).body(new ApiError(message, ""));
        }
        log.error("处理请求失败", cause);
        return ResponseEntity.internalServerError().body(new ApiError("服务内部错误，请稍后重试", ""));
    }
}
