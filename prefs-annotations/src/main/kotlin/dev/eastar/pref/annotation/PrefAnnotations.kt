package dev.eastar.pref.annotation

/**
 * SharedPreferences 입출력 object 생성을 지시하는 spec 마커.
 *
 * 이 애너테이션이 붙은 interface로부터 KSP가 동일 패키지에 `object <이름>`을 생성한다.
 * 생성 object 이름은 interface 이름이 "Preferences"로 끝나지 않으면 "Preferences"를 붙여 결정한다.
 * (예: `AppFirstRun` → `AppFirstRunPreferences`)
 *
 * @param name SharedPreferences 파일명. 생략(빈 문자열)하면 spec(interface) 이름을 그대로 사용한다. (예: `Sample` → `"Sample"`)
 *   주의: 이 값은 디스크 파일명이므로, 기존 저장값과 호환이 필요하면 반드시 명시해야 한다.
 * @param export true면 생성 object의 `prefs: SharedPreferences`를 public으로 노출한다.
 *   외부에서 리스너 여러 개를 직접 등록/해제할 때 사용한다. (기본 private — 값 관찰은 [Flow] 마커가 우선)
 * @param clear true면 전체 키를 삭제하는 `fun clear()`를 생성한다. (로그아웃 등 store 초기화용)
 * @param change true면 값 변경 콜백 등록 함수 `onChange(listener: ((SharedPreferences, String?) -> Unit)?)`를 생성한다.
 *   `XxxPreferences.onChange { sharedPreferences, key -> ... }` 로 등록하고 `onChange(null)` 로 해제한다.
 *   리스너 강한 참조는 생성 object(싱글턴)가 유지한다.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Preferences(
    val name: String = "",
    val export: Boolean = false,
    val clear: Boolean = false,
    val change: Boolean = false,
)

/**
 * DataStore(Preferences) 입출력 object 생성을 지시하는 spec 마커.
 *
 * 이 애너테이션이 붙은 interface로부터 KSP가 동일 패키지에 `object <이름>DataStore`를 생성한다.
 * spec이 선언한 형태만 override로 생성한다. 단, 프로퍼티(flow) 형태는 get/set 을 자동 파생한다.
 * - `val x: Flow<T>` → flow + `getX()`/`setX(value)` 자동 파생 (Boolean getter 는 `isX()`.
 *   같은 base 에 직접 선언하면 그 선언을 사용)
 * - `@Remove`/`@Contains` 마커 → `removeX()`/`containsX()` 자동 파생 (직접 선언 시 그 선언을 사용)
 * - `suspend fun getX(): T` → getter만
 * - `suspend fun setX(value: T)` → setter만
 *
 * 같은 base 이름으로 수렴하는 선언들(예: `val enabled: Flow<Boolean>` + `getEnabled()` + `setEnabled()`)은
 * 하나의 entry로 병합되어 키 상수 1개를 공유한다. 함수 선언에는 비어있지 않은 [Key]가 필수이고
 * (접두사 제거로 인한 암묵 키 금지) 프로퍼티는 생략 시 프로퍼티명이 키다.
 * 같은 base 선언들의 키 값은 일치해야 한다. 기본값 애너테이션은 base당 한 선언에만 붙인다.
 *
 * @param name DataStore 파일명(`files/datastore/<name>.preferences_pb`). 생략(빈 문자열)하면
 *   spec(interface) 이름을 그대로 사용한다. 디스크에 남으므로 기존 저장값과 호환이 필요하면 반드시 명시한다.
 * @param export true면 생성 object의 `dataStore: DataStore<Preferences>`를 public으로 노출한다.
 *   원자적 다중키 `edit` 등 생성 API 밖의 연산을 같은 인스턴스로 직접 수행할 때 사용한다. (기본 private)
 * @param clear true면 전체 키를 삭제하는 `suspend fun clear()`를 생성한다. (로그아웃 등 store 초기화용)
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class DataStore(val name: String = "", val export: Boolean = false, val clear: Boolean = false)

/**
 * property·함수 ↔ SharedPreferences 키 매핑.
 *
 * property 와 동적 키 함수(getXxx(key)/setXxx(key,v)/removeXxx(key)/contains(key)) 양쪽에 붙을 수 있다.
 * 키/접두사/접미사만 담당하며, 기본값은 [IntDefault]/[StringDefault]/[LongDefault]/[BooleanDefault],
 * `contains`/`remove` 함수 생성은 [Contains]/[Remove] 로 분리되어 있다.
 *
 * @param key 저장 키. 생략(빈 문자열)하면 변수명을 그대로 키로 사용한다. (SharedPreferences 동적 키 함수에서는 무의미 — 키는 첫 파라미터)
 *   단, DataStore spec 의 함수 선언에서는 생략 불가 — 접두사 제거로 키가 암묵 유도되는 것을 막는다.
 * @param prefix 키 앞에 붙일 접두사. 최종 키 = `prefix + 기준키 + postfix`.
 *   property 는 상수 조합(`"prefix"+key+"postfix"`), 함수는 런타임 조합(`"prefix" + key파라미터 + "postfix"`)으로 동일하게 적용된다.
 * @param postfix 키 뒤에 붙일 접미사. (prefix 와 동일 규칙)
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class Key(val key: String = "", val prefix: String = "", val postfix: String = "")

/**
 * 붙이면 값 관찰용 `<프로퍼티명>Flow: Flow<T>` 프로퍼티를 생성한다. (SharedPreferences property 전용)
 * 생성 flow 는 현재값을 먼저 방출하고 이후 해당 키 변경마다 방출한다.
 * 값 읽기는 생성 프로퍼티 getter 를 재사용하므로 타입·기본값이 spec 과 항상 일치한다.
 */
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.SOURCE)
annotation class Flow

/**
 * 붙이면 `contains<프로퍼티명>()` 함수를 생성한다. (property/함수 전용, 기본 미생성)
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class Contains

/**
 * 붙이면 `remove<프로퍼티명>()` 함수를 생성한다. (property/함수 전용, 기본 미생성)
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class Remove

/**
 * Int property/함수 의 기본값. 저장값이 없을 때 반환한다. 미지정 시 0.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class IntDefault(val value: Int)

/**
 * non-null String property/함수 의 기본값. 저장값이 없을 때 반환한다. 미지정 시 "".
 * `String?` 에 붙이면 무시되고 항상 null 이 기본값이다.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class StringDefault(val value: String)

/**
 * Long property/함수 의 기본값. 저장값이 없을 때 반환한다. 미지정 시 0L.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class LongDefault(val value: Long)

/**
 * Boolean property/함수 의 기본값. 저장값이 없을 때 반환한다. 미지정 시 false.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class BooleanDefault(val value: Boolean)

/**
 * Float property/함수 의 기본값. 저장값이 없을 때 반환한다. 미지정 시 0f.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class FloatDefault(val value: Float)

/**
 * non-null enum property 의 기본값 enum 상수 이름. 저장값이 없을 때 반환한다.
 * 미지정 시 첫 선언 상수. enum? 에 붙이면 무시되고 null 이 기본값이다.
 * enum 은 `.name`(String)으로 저장되고, 알 수 없는 저장값은 기본값으로 폴백된다.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class EnumDefault(val value: String)
