# Cobweb

Java 21 / Spring Boot / PostgreSQL 18 기반 알고리즘 문제 풀이 MVP입니다.
회원 인증, 문제 작성·검수·조회, 17개 언어 제출, DB 채점 대기열, Docker 실행,
결과·해결 수·랭킹·프로필, 문제 제작·관리 화면, 그룹·시간제 코딩 테스트,
커뮤니티·공지와 관리자 전용 수정 이력을 포함합니다.

## 개발 실행

### 한 번에 실행하기 (권장)

Java JDK 21, Node.js 20 이상/npm과 Docker를 준비하고 Docker Desktop/Engine을 켠 뒤 실행합니다.

```sh
./run.sh
```

- 웹 서버, 별도 채점 워커, 전용 로컬 PostgreSQL을 순서대로 실행합니다. 정상 준비 완료 후 `Ctrl+C`는 이 실행의 프로세스·채점 컨테이너·DB를
  중지하며 DB 데이터와 `.local/run/<프로젝트>/postgres/config.env`는 보존합니다. 기본 프로젝트는 `cobweb-postgres-local`입니다. 기존 MySQL 설정·볼륨을 재사용하거나 지우지 않습니다.
- 기동 도중 실패·취소하거나 준비 완료 후 웹/워커가 비정상 종료되면, 이번 실행의 프로세스를 정리하고 DB의 **시작 전 실행/정지 상태만** 복구합니다.
  이번 실행에서 처음 만든 DB 컨테이너와 비어 있는 전용 네트워크만 제거합니다. 기존 컨테이너·네트워크와 다른 프로젝트는 삭제하지 않습니다.
  **DB 내용·Flyway 변경·데이터 볼륨·설정·인증서·로그·빌드 산출물은 되돌리거나 삭제하지 않습니다.** DB 백업 복원 기능은 아닙니다.
- JAR를 실행별 `logs/<실행 ID>/app.jar`로 복사하고 SHA-256을 대조한 뒤 웹과 워커가 같은 사본을 사용합니다.
  이후 재빌드가 실행 중인 JAR를 덮지 않으며, 워커도 시작 당시의 채점 이미지 ID와 실행별 작업 디렉터리를 사용합니다.
  상태와 로그는 `.local/run/<프로젝트>/postgres/logs/<실행 ID>/`에 남습니다. 정리가 실패하면 잠금을 남기고 복구 미완료를 알립니다.
  `kill -9`, 전원 차단, Docker 자체 장애에는 자동 정리를 보장할 수 없습니다. 프로세스·컨테이너를 확인한 뒤 비어 있는 잠금 디렉터리만 정리하세요.
- 웹 시작 전 동일 JAR의 **로컬 전용 단발 마이그레이션**을 실행합니다. 새 PostgreSQL `postgres` 관리자 자격은
  이 자식 JVM의 Flyway 연결에만 환경변수로 전달하고 앱 datasource와 웹·워커는 `cobweb` 제한 계정을 유지합니다.
  앱 계정에 SUPERUSER 권한을 추가하지 않습니다. 성공 후 컨텍스트·스케줄러·DB 풀을 닫고 정상 종료하며,
  실패·취소 시 웹/워커를 시작하지 않고 실행 상태만 복구합니다. DB 내용은 유지하며 진단은 실행별 `migrate.log`를 확인하세요.
  관리자 비밀번호가 있는 `config.env`를 앱에 직접 가져오지 않으며, 앱에 필요한 키만 실행별 `runtime.properties`(권한 600)에 담습니다.
  단발 마이그레이션은 이 파일만 가져오고 웹·워커만 기존 `.env`의 OAuth/메일 설정도 함께 사용합니다.
  외부 `SPRING_APPLICATION_JSON`, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`,
  `SPRING_CONFIG_LOCATION`/`ADDITIONAL_LOCATION`/`NAME`과 연결값 3개 외의 `SPRING_FLYWAY_*`가
  비어 있지 않으면 실행 전에 거절합니다. 연결값은 전용 로컬 DB·계정으로 덮어쓰며 외부 JVM/Flyway 옵션은 자동으로 적용하지 않습니다.
- HTTP는 **http://localhost:8080**, HTTPS는 **https://localhost:8443**입니다. 두 포트는 프로토콜이 다릅니다.
  `https://localhost:8080`처럼 HTTP 포트에 TLS를 보내면 `Invalid character found in method name [0x16...]` 오류가 납니다.
- 기본 웹 바인딩은 기존 설정대로 `0.0.0.0`입니다. DB는 `127.0.0.1:5433`으로만 노출됩니다.
  기본 인증서는 `localhost`와 `127.0.0.1`에만 유효하므로 서버 LAN IP/외부 도메인 접속용 인증서는 아닙니다.
- 아이디 로그인 화면의 **로그인 유지**를 선택하면 Secure·HttpOnly refresh 쿠키를 기본 14일 유지합니다.
  미선택 시에는 세션 쿠키이며, 브라우저의 종료·세션 복원 정책에 따라 보존될 수 있습니다. 토큰이나 비밀번호를 localStorage에 넣지 않습니다.
  일반 IP의 HTTP 주소에서는 Secure 쿠키를 쓸 수 없으므로 로그인 전에 HTTPS 이동을 안내합니다.
  로컬 HTTPS 커넥터가 켜져 있으면 같은 IP의 설정된 HTTPS 포트로 이동하는 링크를 보여주며, 미설정 시 임의 포트를 추정하지 않습니다.
  `localhost`와 IP 주소는 다른 사이트이므로 최초 로그인은 각각 필요합니다. LAN 접속에는 해당 IP/호스트에 유효하고 접속 기기가 신뢰하는 인증서가 필요하며, 실제 LAN 기기의 신뢰·쿠키 동작은 별도 검증 대상입니다.
- 처음 실행할 때 `.local/run/<프로젝트>/postgres/tls/localhost.p12`와 `localhost.crt`를 생성하고 이후 재사용합니다.
  키 저장소 비밀번호는 개인 `config.env`에 저장하고 프로세스 인자나 로그에 출력하지 않습니다.
  HTTPS 준비 검사는 `curl --cacert`로 이 인증서를 확인하며, 인증서 검증을 끄지 않습니다.
- **자체서명 로컬 인증서는 브라우저에 자동 신뢰되지 않습니다.** 시스템 CA 신뢰 설치나 브라우저 보안 설정 변경은 자동으로 하지 않습니다.
  HTTPS 사용 전 사용자가 인증서의 출처·호스트를 확인하고 해당 개발 환경의 신뢰 정책에 맞게 처리해야 합니다.
  브라우저 인증서 경고를 무시하도록 요구하지 않으며, 공개 배포는 유효한 도메인/인증서의 Caddy 구성을 사용하세요.
- OAuth 공개 주소는 `COBWEB_PUBLIC_BASE_URL` → `PUBLIC_BASE_URL` 쉘 환경 → `https://localhost:<HTTPS 포트>` 순서로 선택합니다.
  명시 주소를 localhost로 덮어쓰지 않으며, 경로·쿼리·사용자정보 없는 HTTPS origin만 받습니다(HTTP는 localhost 루프백만).
  예: `COBWEB_PUBLIC_BASE_URL=https://login.example.com ./run.sh`. `.env` 파일만 바꾸지 말고 위 쉘 환경으로 지정하세요.
  제공자에 등록한 콜백도 해당 공개 주소와 완전히 일치해야 합니다. Google은 일반 LAN IP 콜백을 허용하지 않으므로 소유/승인된 도메인과 유효한 TLS가 필요합니다.
  메일/OAuth 비밀값은 기존 `.env`를 사용하며 설정하지 않으면 실제 제공자 연동은 사용할 수 없습니다.
  같은 쿠키 호스트에서 로그인 시작·콜백을 진행하는 법과 제공자별 설정은 [로컬 OAuth 안내](docs/OAUTH_LOCAL_SETUP.md)를 참고하세요.
- 포트는 `COBWEB_PORT=18080 COBWEB_HTTPS_PORT=18443 ./run.sh`로 바꿀 수 있습니다.
  이전 13언어 이미지는 자동으로 갱신합니다. 같은 언어 세트의 실행기 수정 후 이미지를 강제로 다시 빌드하려면
  `./run.sh --rebuild-judge`, 전체 옵션은 `./run.sh --help`를 사용하세요.

### 수동 HTTP 개발 실행

1. Java 21과 Docker를 준비하고 `.env.example`을 참고해 `.env`에 값을 설정합니다.
   `JWT_SECRET`은 최소 32바이트 임의 비밀값입니다. 메일과 OAuth는 실제 제공자 설정이 필요합니다.
2. `DEV_DB_PASSWORD`, `DEV_ADMIN_PASSWORD`를 설정합니다. 최초 PostgreSQL 초기화에서 비관리자 `cobweb` 계정을 생성합니다.
3. `docker compose -f compose.dev.yaml up -d`
4. `docker build -t cobweb-languages:local judge` (첫 빌드는 여러 컴파일러를 내려받으므로 시간/디스크가 필요합니다.)
5. `JUDGE_ENABLED=true ./gradlew bootRun --args='--spring.profiles.active=local --demo.seed=true'`
6. http://localhost:8080/ 에서 문제 조회·로그인·제출을 사용할 수 있습니다.

ZIP 기반 새 화면 소스는 `frontend/src/`이며 Gradle이 잠금 파일로 설치·빌드해 JAR의 `/ui/`에 포함합니다.
서비스 화면 경로와 기존 `/app.html`은 React로 연결하고, 이전 정적 화면은 `/legacy`에 보존합니다.
2026-10-21 새 React 화면의 API 이식과 로컬 재검증을 완료했습니다. Java/MySQL/Docker 전체 221개와 React 회귀 76개가 통과했고,
별도 웹/자동 워커의 HTTP 연동 13개 경로 및 브라우저의 실제 채점·그룹/코테·커뮤니티/관리자 이력을 확인했습니다.
프론트 테스트는 `npm --prefix frontend test`로 실행합니다. 파일별 순차 실행, V8 힙 192MiB,
프로세스 그룹 RSS 512MiB, 파일별 외부 20초, 출력 2MiB 제한을 적용합니다(macOS/Linux).
제한 초과·감시 실패 시 해당 테스트 프로세스 그룹만 종료하며, 테스트 자체의 타이머에 의존하지 않습니다.
구현 현황은 [PROGRESS.md](PROGRESS.md), 확정 보안 검토는
[보안 검토 기록](docs/security/REVIEW.md)을 참고하세요.
전체 API의 요청·응답·권한, DB와 채점 동작은 [백엔드 구현 명세](docs/BACKEND_SPEC.md)에 정리했습니다.

local 프로필은 5433 포트의 PostgreSQL DB를 사용합니다. Flyway가 PostgreSQL 스키마, AI 리포트, 랭크 점수, 코테 자동완성, 가입 약관과 운영 기능 마이그레이션(V1~V11)을 순서대로 적용합니다. 아래 날짜가 붙은 MySQL 검증 기록은 전환 전 이력입니다.
기본 웹 기동에서는 Lv.0 입문 100문제, Lv.1 SKILLED 75문제, Lv.2 ELITE 90문제, Lv.3 EXPERT 80문제, Lv.4 LEGEND 50문제, Lv.5 MYTHIC 35문제, Lv.6 ABSOLUTE 20문제를 등록합니다.
기존 체인 레이저 1문제까지 합쳐 기본 과정은 **451문제**입니다. 기존 사용자 문제의 번호·제목과 충돌하면
트랜잭션 전체를 중단하며 덮어쓰지 않습니다. 기존 체인 레이저는 ID·제출·테스트를 보존한 채
1100번으로 보존한 뒤 ELITE 과정 등록 시 같은 ID로 공개를 복구합니다. SKILLED는 1101~1175, 새 ELITE는 1176~1265,
EXPERT는 1266~1345, LEGEND는 1346~1395, MYTHIC은 1396~1430, ABSOLUTE는 1431~1450입니다. 기존 과정 JSON과 등록된 문제의 관리자 수정 내용을 덮어쓰지 않습니다.
전체 기본 과정을 끄려면 `--curriculum.level0.enabled=false`를 명시합니다. 이때만 `demo.seed=true`의
기존 체인 레이저 데모가 동작하며, 이미 보관한 체인 레이저를 1000번에 다시 만들지는 않습니다.
작성자는 로그인할 수 없는 `cobweb-system` 계정입니다. 실제 사용자 계정과의 충돌은 거절합니다.
공개 API는 예제 입력과 출력을 제공합니다. 정답 코드와 비공개 채점 데이터는 서버에서 관리합니다.

`/steps`에서 Lv.4~6 챕터를 선택하면 공개 중인 과정 문제를 번호순으로 볼 수 있습니다.
각 문제에 해설이 있는 공개 예제 두 개를 제공합니다. 공개 예제와 별도로 LEGEND는 825개,
MYTHIC은 677개, ABSOLUTE는 353개의 비공개 채점 케이스를 사용합니다.
세 과정의 기준 풀이와 입력을 재검증하려면 아래 명령을 실행하세요.

```bash
python3 -B scripts/build-legend-catalog.py --check
python3 -B scripts/build-mythic-catalog.py --check
python3 -B scripts/build-absolute-catalog.py --check
```

각 문제의 가장 큰 저장 입력을 Docker 채점기로 검증하는 Gradle 테스트는
`ADVANCED_CATALOG_DOCKER_TEST=true ./gradlew test --tests '*AdvancedCatalogJudgeTest'`입니다.

고급 과정의 시간 제한은 네이티브 언어의 기본 시간을 기준으로 Python·Ruby·PHP에 2배,
Java·Kotlin·C#·JavaScript·TypeScript·Dart에 1.5배를 적용합니다(케이스당 최대 10초).
풀이 화면은 선택한 언어에 맞춘 시간을 표시하며 테스트와 정식 채점에 같은 시간을 적용합니다.
15개 함수형 언어의 공통 `int` 인자·결과는 부호 있는 32비트입니다. 더 큰 수가 필요한 문제는
문제별 명세에서 중간 계산의 정밀도와 결과 형식(10진 문자열, 나머지 등)을 명시합니다.

### OJ Level 0 — 기초 문법 100문제

문제의 단일 원본은 `src/main/resources/problems/level0.json`입니다. `1000~1099` 전부 INITIATE이며,
Lv.0-1~5를 각각 INITIATE 5~1로 나눕니다. 199개 공개 예제, 812개 비공개 테스트와 Python 정답 100개를 포함합니다.
첫 Hello World도 표준 출력 대신 인자 없는 함수가 문자열을 반환합니다. 1097·1098번은 요청한 대로 `solution`,
나머지는 `sol`을 사용합니다. 반복문·함수 사용은 학습 목표이며 채점기는 특정 구문 사용을 강제하지 않습니다.

SQL·엄랭을 제외한 15개 언어에 공개 서명 기반 시작 코드를 제공합니다. `GENERIC_V1`은 인자 0~6개와
`int`·`float`·`bool`·`string`·`int[]`·`string[]`·`int[][]`·`string[][]`을 지원합니다. 정수는 32비트, 문자열은 ASCII이며
테스트 입력은 `{"args":[...]}`입니다. JSON 반환값의 문자열·배열 순서·불리언·정수는 정확히 비교하고,
실수에는 절대/상대 오차 1e-9를 적용합니다. C·LLVM IR의 포인터/길이 규약은 `judge/function/GENERIC.md`를 참고하세요.
공개 서명만 API로 전달하며 참고 정답·비공개 테스트는 기존 관리 권한 경계 안에 둡니다.
가져오기 이력으로 재시작 때 중복을 막고 등록 후 관리자가 바꾼 문제 내용·공개 상태를 덮어쓰지 않습니다.

추가 과정의 원본은 `src/main/resources/problems/level1.json`부터 `level6.json`까지입니다. 각 영역의 SKILLED 등급은 5·4·3·2·1,
ELITE의 여섯 영역은 5·4·3·3·2·1, EXPERT의 다섯 영역은 16문제씩 5·4·3·2·1로 배정합니다.
EXPERT는 문제마다 공개 예제 2개, Python 기준 풀이와 총 1,187개 비공개 채점 케이스를 포함합니다.
원본 정의 `scripts/expert_catalog/part1.py`~`part3.py`에서 `python3 -I -B scripts/build-expert-catalog.py`로 `level3.json`을 재생성합니다.
80문제의 번호·제목·함수 서명, 결정 규칙과 독립 검증 명령은 [EXPERT 과정 명세](docs/EXPERT_CURRICULUM.md)를 참고하세요.
채점기는 알고리즘 선택이나 특정 구문 사용 자체를 강제하지 않습니다.
일반 함수 입력·정답 JSON은 각각 UTF-8 16MiB, 모든 인자에 걸친 배열 슬롯(바깥 행+내부 원소) 합은 100만 개까지입니다.
행 길이가 다른 중첩 배열과 빈 행을 지원합니다. 문자열 하나는 16KiB ASCII, private 테스트 묶음은 32MiB,
범용 함수 제작 JSON 전체는40MiB까지입니다(일반 문제 제작은 기존2MiB).
풀이 화면은 공개 예제 최대 2개로 테스트하며 케이스별 입력값, 예상 출력, 실제 출력을 표시합니다.
`비공개 채점`을 선택하면 서버가 실제 채점 케이스 2개를 실행하고 통과 여부와 시간만 표시합니다.
테스트 케이스, 실행 출력, 정식 채점 결과는 같은 내부 스크롤 영역의 탭에서 전환합니다. 제출하면 채점 결과 탭이 열립니다. 공개 테스트는 입력·예상값·표시 출력마다 UTF-8 64KiB 상한을 적용합니다.

문제 제작 HTTP 본문은 스트리밍40MiB 상한과 JVM당 동시1개 제한으로 보호합니다. 웹·워커·단발 마이그레이션의
JVM 힙은 각각64MiB로 시작해512MiB까지만 사용하며 OOM 시 종료합니다. 이는 Docker·DB·JVM 비힙을 포함한 전체 메모리 상한은 아닙니다.

콘텐츠 독립 검증은 `python3 -I -B -m unittest discover -s src/test/python -p 'test_level0_catalog.py'`,
실제 15언어 ABI 검증은 `DOCKER_JUDGE_TEST=true`, 100개 정답 전체 Docker 검증은
`GENERIC_CATALOG_DOCKER_TEST=true`를 추가해 Gradle 테스트를 실행합니다.
EXPERT 80문제만 별도로 실제 Docker에서 재채점하려면 `EXPERT_CATALOG_DOCKER_TEST=true`와
`--tests '*GenericExpertCatalogJudgeTest'`를 사용합니다. 이전 과정 전체 재채점과 분리된 선택 검사이며 상세 명령은 [EXPERT 검증 안내](docs/EXPERT_CURRICULUM.md#생성과-검증)를 따르세요.
새 이미지는 `17-v3-generic-nested`로 구분해 이전 캐시를 무효화합니다.
`GET /api/ready`는 ApplicationRunner와 문제 등록 트랜잭션이 끝나기 전 503, 트래픽 수신 가능 상태가 된 뒤
200을 반환합니다. `run.sh`도 이 응답을 확인하므로 HTTP 포트가 먼저 열렸다는 이유만으로 준비 완료를 선언하지 않습니다.
분리된 `compose.worker.yaml`의 워커는 입문 과정 가져오기를 끄며 웹만 등록을 담당합니다.

`bootJar`는 `verifyCurriculumCatalogs`로 Lv.0~6 파일·번호·랭크·함수 ABI·전역 제목을 먼저 검사합니다.
카탈로그 누락이나 언어 예약어 인자 때문에 웹 기동 중 실패하기 전에 빌드를 거절하며, 이 검사는 DB나 참고 풀이를 실행하지 않습니다.

### AI 학습 리포트

**내 활동 → AI 리포트**에서 최근 1년 풀이 잔디, 회차별 육각형, 해결능력 점수와 짧은 피드백을 확인합니다. 새 회차에는 첫 제출 정답 수와 자주 나온 오류의 연습 팁을 함께 표시합니다. 직전 회차와 정답률을 비교하고 최근 회차와 주제가 겹치는 미해결 공개 문제를 최대 3개까지 바로 열 수 있습니다.
공개 연습 문제를 처음 맞힌 기록이 5개 쌓이면 리포트 페이지를 열 때 다음 회차를 생성합니다.
생성을 켜려면 서버 `.env`에 `OPENAI_API_KEY`와 `OPENAI_ENABLED=true`를 설정하고 재기동합니다.
기본 모델은 `gpt-6-luna`, 추론은 `none`입니다. [AI 리포트 운영 안내](docs/OPENAI_PREPARATION.md)를 참고하세요.

### 게시글 요약과 문제 힌트

로그인한 회원은 글 상세의 **AI 글 요약 보기**로 2~3문장 요약을 요청할 수 있습니다. 본문에서 공백·기호·낱자 등을 제외한 글자가 300자 이상이어야 합니다. 반복 문구, 의미 없는 자판 입력, 같은 작성자가 24시간 안에 공백만 달리해 다시 올린 글은 제외합니다. 긴 본문은 구간별로 읽은 뒤 합칩니다.
공개 연습 문제의 **AI 힌트 보기**는 관찰, 접근 방법, 경계 조건을 한 단계씩 엽니다. 생성에는 공개된 문제 설명·입출력 규격·제한만 사용하며, 그룹·비공개·시험 문제는 대상에서 제외합니다.

두 기능은 위의 서버 전용 OpenAI 설정을 사용합니다. `POST /api/community/posts/{id}/summary`는 현재 게시글 `version`을 받고, `POST /api/problems/{number}/hints`는 본문 없이 호출합니다. Flyway V11이 결과와 예약을 저장하며, 같은 내용의 요청은 계정 간 결과를 재사용합니다. 두 기능을 합친 새 생성 한도는 한국시간 하루 계정당 10회, 전체 100회이고 캐시 조회는 횟수를 소모하지 않습니다.


### 문제 추천 (로지스틱 회귀)

대시보드(`/dashboard`)의 **AI 추천 문제**와 `GET /api/recommendations/problems?limit=10`(로그인 필요, 1~50, 기본 10)은 아직 풀지 않은 공개 연습 문제 중 **첫 제출에서 맞힐 확률**이 약 65%에 가까운 문제부터 돌려줍니다. 외부 AI 서비스와 새 테이블은 쓰지 않습니다.

- 예측: 사전 가중치 쪽으로 규제한 로지스틱 회귀를 서버가 뉴턴 방법으로 직접 학습합니다. 학습 표본은 사용자별 각 공개 연습 문제의 **첫 판정**(대회 제출·미채점 결과 제외)이며, 사용자 특징은 그 제출 **이전** 기록만 사용합니다.
- 특징: 문제 난이도, 내 최고 해결 난이도와의 차이, 내 첫 제출 정답률, 주제별 숙련도(AI 학습 리포트와 같은 주제 분류), 다른 사용자의 첫 제출 정답률, 해결 경험량.
- 기록이 부족하면(표본 60건 미만, 또는 정답·오답 한쪽이 10건 미만) 난이도 중심의 기본 가중치로 추천하며 응답 `model.source`가 `PRIOR`, 학습했다면 `TRAINED`입니다. 모델은 서버 메모리에 15분 보관한 뒤 다음 요청에서 다시 학습합니다. 학습에 실패해도 이전 모델이나 기본 가중치로 계속 응답합니다.
- 응답 `data`: `{model:{source,trainingSamples,trainedAt}, items:[{number,title,rankType,rankInt,tags,solveProbability}]}`. 풀었거나 비공개·그룹·시험 문제는 포함하지 않습니다.

### 2026-10-26 문제별 시작 코드와 코드 편집기

활성 React 화면의 일반 풀이·그룹 시험·제작 코드 입력은 CodeMirror 6를 사용합니다. 언어를 처음 선택하면 문제에 등록된
공개 `starterCodes`를 우선 채우고, 등록값이 없으면 실행 방식에 맞는 기본 틀을 사용합니다. 언어별 작성 내용은 현재 화면의
메모리에 보존하므로 다시 선택해도 덮어쓰지 않으며, 계정 전환·이탈 시 지웁니다. 제작 화면의 **공개 시작 코드 추가**로
문제별 매개변수와 언어별 선언을 직접 등록할 수 있습니다. 이는 비공개 정답 코드와 별개이며 정답에서 자동 추출하지 않습니다.

- **문법 추천**: 17개 언어의 키워드·주요 내장 이름·문법 스니펫과 현재 문서의 이름을 입력 중 또는 `Ctrl+Space`로 추천합니다.
  모든 외부 라이브러리 API나 프로젝트 전체 타입 추론을 제공하는 의미 분석/LSP는 아닙니다. 소스를 외부 언어 서버로 보내지 않습니다.
- **괄호 자동 닫기·자동 들여쓰기·문법 강조**: 언어별 규칙을 사용하며 `편집기 설정`에서 문법 추천과 함께 네 기능을 각각 켜고 끕니다.
  자동 들여쓰기는 Python 블록·중괄호 등 언어 구문에 맞춰 동작합니다. Tab은 공백 4개, Shift+Tab은 내어쓰기이며 Esc 다음 Tab으로 포커스를 이동합니다.
- 설정은 `localStorage`의 `cobweb.editor.preferences.v1`에 boolean 네 개만 저장합니다. 답안·참고 정답·시작 코드의 편집 내용이나 인증 토큰은 저장하지 않습니다.

기본 FUNCTION 시작 코드는 공개 `GENERIC_V1` 서명 또는 기존 `CHAIN_LASER_V1` 규격을 사용합니다. 규격이 확인되지 않은
레거시 FUNCTION은 매개변수를 추측하지 않습니다. **시작 코드 등록 자체는 채점 ABI 변경 기능이 아닙니다.** 범용 규격은
별도의 공개 `functionSignature`에서 인자·반환형을 지정하며, STDIN은 입력을 읽고 정답을 출력하는 프로그램이 필요합니다.
`starterCodes`는 언어당 하나, 허용 언어 내 최대 17개, 코드마다 UTF-8 64KiB 이내입니다. 생략한 수정 요청은 기존 시작 코드를
유지하고 `[]`는 명시적으로 비웁니다. V15는 시작 코드 전용 테이블만 추가하고 기존 문제·정답·테스트를 덮어쓰지 않습니다.

## 테스트

별도 테스트 DB `cobweb_test`를 준비합니다. 기존 개발 DB를 테스트 대상으로 지정하지 마세요.

```sh
docker run -d --name cobweb-mvp-test-postgres \
  -p 127.0.0.1:15433:5432 \
  -e POSTGRES_USER=cobweb -e POSTGRES_PASSWORD=cobweb-test-only \
  -e POSTGRES_DB=cobweb_test postgres:18
docker build -t cobweb-languages:local judge
DOCKER_JUDGE_TEST=true ./gradlew build
```

이미 해당 테스트 컨테이너가 있으면 `docker start cobweb-mvp-test-postgres`를 사용합니다. 이 예제의 계정·암호는 분리 테스트 전용이며 운영에 사용하지 않습니다.
다른 테스트 DB는 `TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`로 지정합니다.
Docker 테스트는 `DOCKER_JUDGE_TEST=true`일 때 실제 컨테이너를 사용합니다.
빌드 보고서는 `build/reports/tests/test/index.html`에 생성됩니다.
브라우저 인증 흐름의 가벼운 회귀 검사는 `node src/test/js/app-auth.test.cjs`로 실행합니다.

### CI와 같은 로컬 검증

`bash scripts/verify-ci-local.sh static`은 Node 인증·세션 경합·문제 편집·그룹·커뮤니티·코드 들여쓰기·Markdown의 7종 회귀와 개발·웹·워커 Compose 설정을 검사합니다.
`static`에는 React 회귀, Python 회귀와 `run.sh` 격리 회귀 45개도 포함합니다.
런처 회귀는 모의 명령을 사용하므로 실제 Docker·DB·서비스를 변경하지 않습니다. 별도 실행은 `bash src/test/bash/run-sh.test.sh`입니다.
`quick`은 여기에 PostgreSQL 연동 테스트를 추가하고, `full`은 채점 이미지를 빌드한 뒤 Docker를 포함한
전체 빌드와 결과 검사를 실행합니다. `all`은 두 경로를 순서대로 실행합니다. 이 스크립트는
`.env` 대신 전용 로컬 테스트 DB와 테스트용 값만 사용합니다. 기본은 `127.0.0.1:15433/cobweb_test`이며,
`TEST_DB_URL=jdbc:postgresql://127.0.0.1:15433/cobweb_feature_test`도 명시적으로 지정할 수 있습니다.
재검증용 새 DB `jdbc:postgresql://127.0.0.1:15433/cobweb_revalidation_test`도 허용합니다.
기존 MySQL 테스트 DB를 이 URL로 바꾸어 재사용하지 말고 새로운 PostgreSQL 테스트 DB를 사용하세요.

`scripts/verify-local-linkage.py`는 **체인 레이저 전용 fixture**의 별도 웹/자동 워커 HTTP 연동 검사입니다.
서버나 DB를 만들지 않으며, 대상은 전용 PostgreSQL 컨테이너 `cobweb-feature-verify-postgres`의 `cobweb_linkage_test`와
`127.0.0.1:18083`으로 고정합니다. PostgreSQL 초기 스키마 적용 성공을 요구합니다.
1000번이 공개 체인 레이저 FUNCTION이고 비공개 10케이스를 갖는 당시 fixture가 필요합니다.
Lv.0 가져오기를 끈 웹/워커와 test 프로필의 고정 테스트 JWT 키를 사용하는 격리 검증에만 적용하세요. 테스트 계정은 자체 생성하며 다른 DB의 암호 해시를 복사하지 않습니다.
현재 V21·Lv.0 기본 환경에는 그대로 실행할 수 없으며, 맞추려고 기존 DB를 다운그레이드하거나 문제를 되돌리지 마세요.
현재 범용 함수의 HTTP→DB 큐→실제 워커·판정 재사용은 전체 Gradle 검사의 `Level0GenericWorkerIntegrationTest`로 확인합니다.
레거시 검사는 `.env` 없는 임시 디렉터리와 테스트용 DB/JWT/메일/OAuth 설정·검증 계정을 사용하며 실제 외부 연동을 사용하지 않습니다.
프록시·리다이렉트를 차단하고 테스트 시간창만 SQL로 조정하며, 제작/공개/커뮤니티·그룹/시험·답안/다시보기는 HTTP로 검사합니다.
콘텐츠·이력·DB는 삭제하지 않습니다.
2026-10-21 최종 로컬 결과는 Java/MySQL/Docker 221개(실패·오류·건너뜀 0), React 76개, 런처 격리 27개,
엄랭 Python 23개, 레거시 Node 7종 및 Compose 3종 통과입니다. React 테스트 그룹의 관측 최대 RSS는 221MiB였으며 npm 감사의 알려진 취약점은 0개였습니다.
실제 외부 OAuth·SMTP, 운영 배포·부하, AMD64 실행과 원격 CI는 별도 검증입니다.
17언어·15개 FUNCTION 어댑터와 실제 HTTP/워커 채점의 상세 증거·검증 경계는 `PROGRESS.md`를 참고하세요.

`.github/workflows/ci.yml`은 push·PR마다 빠른 검사와 17언어 Docker 전체 검사를 실행하도록
구성되어 있습니다. Docker 테스트 보고서가 없거나 언어별·FUNCTION·HTTP 워커 테스트가
건너뛰어지면 전체 검사도 실패합니다. 결과와 로그는 7일 보관합니다. 실제 GitHub 실행과
보호 브랜치의 필수 상태 검사 설정은 저장소에서 확인해야 합니다.

## API

기존 인증 API는 `/api/auth`, 이메일 인증은 `/api/email-verifications`입니다.
새 API 응답은 기존 `{success, data, message}`를 유지하고 오류 분류 `errorCode`와 진단용 `errorId`를 추가합니다(성공 시 null).
비공개 자료는 원저작자·허용된 그룹 관리자·플랫폼 운영자만 접근하며, 타인은 존재를 숨기는 404를 받습니다.
그룹의 일반 회원 권한은 현재 ACTIVE 계정과 ACCEPTED 그룹에서만 유효합니다. 운영자 관리 권한은 시험 응시를 대신하지 않습니다.
API·인증 필터·프런트 요청/렌더 경계에서 오류를 분류하며, 서버 내부 메시지·SQL·토큰·제출 코드는 응답에 포함하지 않습니다.

회원가입 `POST /api/auth/signup`에는 `username`, `email`, `password`,
`verificationCode`(JOIN 인증을 확인한 숫자 8자리 코드), `acceptedTermsVersion`이 필요합니다.
`/terms`의 약관에 동의한 경우 현재 버전 `2026-11-20`을 전송합니다. 서버는 가입 트랜잭션에서 동의한 버전과 UTC 시각을 기록합니다.
신규 Google·GitHub 계정은 `/signup/social`에서 동의한 뒤 제공자 인증을 완료합니다. 기존 소셜 계정은 원래 로그인 흐름을 사용합니다.
인증 완료 상태만 공유해서 다른 사람이 가입하는 것을 막기 위해 가입 시에도 코드를 확인합니다.
이메일 중복 409도 유효한 코드를 확인한 뒤에만 반환합니다.
코드가 만료됐다면 새 코드를 발급받아 다시 인증해야 합니다.

| 경로 | 기능 | 권한 |
|---|---|---|
| GET /api/languages | 지원 언어 ID·이름·허용 실행 방식 | 공개 |
| GET /api/problems?page=0&search=제목 | 공개 문제 목록 (30개) | 공개 |
| GET /api/problems/{번호} | 본문·예제 | 공개 문제/작성자/운영자/소속 그룹 |
| POST /api/problems | 초안 생성, 번호 자동 발급 | 로그인 |
| PUT /api/problems/{번호} | 수정 가능한 초안·비공개/보관 문제 편집 | 작성자/운영자/그룹 편집 권한 |
| POST /api/problems/{번호}/review-request | 테스트·정답 확인 후 검수 요청 | 작성자/운영자/그룹 제작·편집 권한 |
| POST /api/problems/{번호}/review | 승인·반려·보관 | OPERATOR/DEVELOPER 또는 그룹 검수 권한 |
| POST /api/submissions | 언어 선택 및 코드 제출 | 로그인 |
| GET /api/submissions | 일반 내 제출 50개 (시험 제외) | 로그인 |
| GET /api/submissions/{id} | 일반 제출 판정과 케이스 결과 | 제출자 또는 운영자 |
| GET /api/groups/{groupId}/contests/{contestId}/submissions/{id} | 해당 시험의 제출 코드와 판정 | 시험 내 본인 열람 또는 결과 조회 권한 |
| GET /api/terms/current | 현재 약관 판본, 시행일, 운영자와 문의 이메일 | 공개 |
| GET /api/submissions/{id}/source | 일반 제출의 코드 원문 | 제출한 본인 |
| GET /api/ranking?page=0 | 누적 점수 순 랭킹 | 공개 |
| GET /api/recommendations/problems?limit=10 | 첫 제출 정답 확률 예측 기반 미해결 문제 추천 | 로그인 |
| GET /api/profiles/{username} | 공개 프로필과 공개 해결 문제 | 공개 |
| GET /api/me | 내 프로필 | 로그인 |
| PATCH /api/me | 아이디, 소개, GitHub URL 수정 | 로그인 |

제출 요청 예: `{"problemNumber":1000,"language":"PYTHON","sourceCode":"def sol(matrix, target): ..."}`.
`language`를 생략한 이전 클라이언트는 Python으로 처리합니다. 알 수 없는 ID나 문제 형식과 맞지 않는
언어는 400으로 거절하며, 문제 상세의 `languages`에 실제 허용 ID가 내려옵니다.
제출 목록/상세에도 `language`를 반환합니다. 컴파일 실패는 `COMPILATION_ERROR`로 표시합니다.
문제 작성 필드는 `ProblemRequests.Write`, 검수는 `{"status":"PUBLISHED","cause":"검수 완료"}`입니다.
초안 → 검수 요청 → 공개/반려 흐름입니다. 일반 공개 문제는 운영자가 먼저 비공개로,
그룹 문제는 먼저 보관 상태로 전환해야 수정할 수 있습니다. 시험에 연결된 문제는 원본 보존을 위해 수정할 수 없습니다.

### 새 사용자 화면과 관리 기능

- 일반 풀이·코테 풀이·제작 정답 코드 입력란은 Tab 공백 4칸, Shift+Tab 내어쓰기, Enter 자동 들여쓰기를 지원합니다.
  여러 줄 선택도 처리하며 IME 조합은 방해하지 않습니다. Esc 다음 Tab으로 입력란 밖으로 이동할 수 있습니다.
- 문제 설명·입출력 설명·제한·예제와 검수 화면은 코드 블록, 인라인 코드, 강조, 표, 목록 등 Markdown을 표시합니다.
  일반 입출력 예제의 공백은 그대로 보존합니다. 고정 버전 lexer의 토큰에서 허용 DOM만 생성하고 raw HTML은 실행하지 않습니다.
  `javascript:`/`data:` 등 실행형 링크는 만들지 않고, 이미지는 자동 외부 요청 대신 링크로 표시합니다.
- `/create`: 예제·비공개 테스트 추가/삭제, 언어·태그·출처 선택, 정답 코드 붙여넣기 또는 UTF-8 파일 첨부, 초안 편집·검수 요청.
  정답 파일은 언어별 하나, 최대 64KiB입니다. 초안에는 정답/테스트가 없어도 되지만 게시 전에는 필요합니다.
  제목은 공백 정규화 및 DB unique 제약으로 일반 문제 전체 또는 각 그룹 안에서 중복을 금지합니다.
- `/admin/review`: 운영자 문제 목록·검색·검수·공개/비공개 전환. 그룹 문제는 전체 공개로 전환하지 않습니다.
- `/admin`의 **채점 현황**에서 대기·채점 중인 제출, 최장 대기 시간, 최근 24시간 시스템 오류, 검수 대기를 확인합니다. 상태와 언어로 제출 목록을 좁힐 수 있습니다.
- **정답 검증·재채점**은 채점 워커가 처리합니다. 검수 화면에서 등록된 참고 풀이를 공개 예제·활성 비공개 케이스에 실행해 예상·실제 출력을 비교합니다. 판정 수정은 문제 전체 또는 해당 제출만 미리 실행하고 영향을 확인한 뒤 확정합니다. 일반 문제는 개인 점수·등급, 시험 문제는 해당 시험의 순위를 계산합니다. 이전 판정과 변경 사유는 작업 이력에 남습니다.
- **이의제기**에서 문제 오류와 채점 이의를 접수하고 담당자·답변·처리 상태를 관리합니다. 회원은 문제 및 제출 화면에서 접수하고 `내 활동 → 내 문의`에서 결과를 확인합니다. 시험 신고는 해당 시험 화면에서 조회합니다.
- **회원 이용 제한**에서 게시글 또는 댓글·답글 작성과 수정을 각각 제한합니다. 사유와 만료 시각을 기록하고 즉시 해제할 수 있습니다.
- **예약 공개**에서는 검수를 마친 비공개 일반 문제를 묶어 한국 시각으로 공개하거나 대기 중에 취소합니다. 공개를 요청한 검수 대기 문제는 예약 시 함께 승인할 수 있습니다. 예약 후 판본·권한·공개 요건이 달라진 묶음은 실패 사유를 남깁니다. 웹은 실행 중 5초마다, 절전 후에는 기동 시 밀린 예약을 처리합니다.
- **AI 리포트 사용량**은 한국 날짜별 생성 시도·성공·실패와 남은 일일 한도를 표시합니다. 신규 생성을 일시 중지하면 이미 접수한 작업은 마무리되고 기존 리포트는 계속 열람할 수 있습니다.
- `/groups`: 50문제 이상 해결한 회원이 일반 그룹을 생성하며 소유 그룹 포함 일반 그룹 동시 가입 3개까지입니다.
  모든 계정이 자동으로 속하는 내장 `COBWEB GROUP`은 이 상한에서 제외하므로 총 4개까지 표시될 수 있습니다.
  내장 그룹에서는 탈퇴·강퇴·사용자 OWNER 지정·이름/상태/고유 키 변경을 허용하지 않습니다. 플랫폼 운영 권한은 기존대로입니다.
  기본 역할 5개+커스텀 최대 3개, 기능별 권한 11개를 설정합니다. 소유자 역할은 잠금 방지용으로 고정합니다.
  그룹 문제는 그룹 검색에서만 보이며, 검수 권한자는 그룹 관리 목록에서 승인·반려합니다.
- 그룹 화면의 `새 코테 만들기`에서 `/groups/{id}/mkct`로 이동해 시험 시간, 출제 문제, 편집기 자동완성과 다시보기 허용 여부를 설정합니다.
  응시자는 대기실에서 시작 시각을 확인하고, 시작 후에는 남은 시간과 출제 문제를 봅니다. 코테 답안과 실시간 결과는 시험 안에서 조회하며, 일반 해결 수·제출 수·랭킹에서 제외합니다.
  종료 후 다시보기는 응시 기록이 있는 회원에게만 허용합니다. 시작 후 문제·시간 변경은 금지합니다.
  응시 중 보낸 질문에 운영자가 개별 답변하거나 전체 공지를 게시할 수 있습니다. 전체 공지에는 답변만 게시됩니다. 결과 조회 권한자는 참가자별 각 문제의 시도 횟수와 첫 정답 시각을 보고 CSV를 내려받을 수 있습니다.
  시험 복제 시 새 시작·종료 시각을 지정합니다. 문제 순서와 시험 설정만 이어받으며 제출·점수·질문·공지는 새로 시작합니다. 다른 그룹에 복제할 때는 양쪽 권한과 문제 충돌을 검사합니다.
- `/community`, `/notices`: 하드웨어·소프트웨어·정보·문제 질문·전공 질문·일반 게시판과 운영자 공지.
  댓글→대댓글→대대댓글까지 지원하고 부모별 20개 더보기로 읽습니다.
  작성자/운영자가 수정·삭제하며 삭제는 soft delete입니다. 원문, 이전/이후 버전, 수정자,
  문제 연결 스냅샷은 DB에 보존하고 운영자만 이력 조회·복원할 수 있습니다.

응시 중에는 복사·잘라내기·붙여넣기와 드래그 입력을 차단합니다. 캡처 보호를 켠 시험에서는 브라우저에 전달된 스크린샷 단축키 신호를 기록하고 화면을 새로고침합니다. 이때 미제출 코드는 사라질 수 있습니다. 창 전환 보호는 별도로 설정합니다.
운영체제 캡처와 다른 기기 사용을 완전히 차단할 수 없으며, 이벤트만으로 부정행위를 확정하지 않습니다.
제작 화면의 추가 버튼으로 공개 예제 최대 20개·비공개 테스트 최대 50개를 입력할 수 있습니다.

## 지원 언어

초기 언어 구성은 2026-09-17, 보안 패치와 Go 갱신은 2026-10-02 ARM64 Docker 이미지에서 확인했습니다. OS 패키지 및 이미지 태그 재빌드 시
패치 버전은 달라질 수 있습니다. 운영에서는 검증한 이미지 digest와 워커 CPU 아키텍처를 통일하세요.

| API ID | 언어·도구 체인 | 파일 / 진입점 |
|---|---|---|
| PYTHON | Python 3.12.3 | main.py |
| C | GCC 13.3 / C17 | main.c / main |
| CPP | GCC 13.3 / C++20 | main.cpp / main |
| JAVA | OpenJDK 21.0.12 | Main.java / public class Main |
| JAVASCRIPT | Node.js 24.21.0 | main.js / CommonJS |
| TYPESCRIPT | TypeScript 5.9.3 + Node.js 24 | main.ts → CommonJS, Node 타입 제공 |
| CSHARP | .NET SDK 10.0.401 / net10.0 | Main.cs / Main 또는 최상위 문장 |
| GO | Go 1.26.8 | main.go / package main |
| RUST | rustc 1.75.0 / edition 2021 | main.rs / fn main |
| KOTLIN | Kotlin 2.2.21 / JVM 21 | Main.kt / fun main |
| SQL | SQLite 3.45.1 | query.sql / 단일 읽기 쿼리 |
| RUBY | Ruby 3.2.3 | main.rb |
| LLVM_IR | Clang/LLVM 18.1.3 | main.ll / main 진입점 |
| PASCAL | Free Pascal 3.2.2 / Object Pascal 모드 | main.pas / program Main |
| PHP | PHP CLI 8.3.6 (Ubuntu 보안 패키지) | main.php / `<?php`로 시작 |
| DART | Dart SDK 3.13.5 / AOT 네이티브 실행 | main.dart / void main() |
| UMJUNSIK | 엄랭 v2 / 공식 Python 구현 기반 | main.umm / `어떻게` … `이 사람이름이냐ㅋㅋ` |

엄랭은 [공식 저장소](https://github.com/rycont/umjunsik-lang)의 Python 인터프리터를 고정 커밋으로 포함합니다.
MIT 라이선스·출처·원본 해시와 채점용 CLI의 보완 내역은 `judge/vendor/umjunsik/`에서 확인할 수 있습니다.
별도 웹 서비스나 임의 다운로드 없이 다른 언어와 동일한 격리 컨테이너에서 실행합니다.
추가 4언어의 위 버전은 2026-10-20 ARM64 이미지에서 확인했습니다.

현재 단일 소스 파일과 설치된 표준 라이브러리만 지원합니다. 제출 중 npm/NuGet/Go module/Cargo
다운로드, 사용자 빌드 스크립트·컴파일 옵션·다중 파일 업로드는 허용하지 않습니다.
언어를 추가하려면 Java 허용 목록, 고정 실행기, 이미지, 실제 Docker 회귀 테스트를 함께 변경해야 합니다.

## 채점 규칙

- STDIN: SQL 이외 16개 언어. 표준 입력을 읽고 표준 출력으로 답을 반환합니다.
- FUNCTION: `GENERIC_V1` 공개 서명이 있는 문제와 기존 체인 레이저 규격은 SQL·엄랭을 제외한 15개 언어를 지원합니다.
  서명이 없는 기존 비정형 문제는 데이터 수정 없이 Python만 노출합니다. 제출 파일에는 `main`을 작성하지 않고
  문제에 표시된 함수 이름과 인자·반환형을 사용하세요. 아래 고정 시그니처는 보관한 체인 레이저 전용입니다.
- SQL: SQLite만 허용합니다. 테스트 입력은 `CREATE TABLE`/`INSERT` 초기화 SQL이고 제출은
  `SELECT`/`WITH` 등 단일 읽기 쿼리입니다. 매 케이스마다 새 메모리 DB를 만들어 원래 서비스 DB와 격리합니다.
  결과는 헤더 없는 TSV, NULL은 `NULL`, 개행은 LF입니다. 탭/개행/따옴표가 든 값은 CSV 방식으로 인용합니다.
  순서가 중요한 문제는 `ORDER BY`를 명시하세요. 쓰기/ATTACH/확장 로딩/CLI 명령은 거절합니다.
- 공개 `functionSignature`가 없는 FUNCTION 문제의 각 테스트 입력은 `{"matrix":[...],"target":[행,열]}`이며 `matrix`는
  0/1 값으로 이뤄진 정확한 15×15 배열, target의 두 좌표는 각각 0–14여야 합니다. 정답은 정확히
  JSON `true` 또는 `false`입니다. 생성·수정 시 규격 위반 테스트는 400으로 거절합니다.
- 범용 함수 이외의 비교는 양 끝 공백을 제거한 문자열 일치입니다. EFFICIENCY/사용자 지정 검사기는 아직 지원하지 않습니다.

함수형 테스트 입력은 기존 JSON 형식을 유지합니다. 고정 실행기가 행렬과 목표 좌표를 각 언어의
자료형으로 변환한 뒤 함수를 한 번 호출하며, 결과는 반드시 불리언이어야 합니다. JavaScript는
함수 선언 또는 CommonJS export를, TypeScript는 `export function sol`을 사용합니다.

| 언어 | FUNCTION 제출 시그니처 |
|---|---|
| Python | `def sol(matrix, target) -> bool` (`target`은 tuple) |
| C | `bool sol(const int matrix[15][15], int target_row, int target_col)` |
| C++ | `bool sol(const std::vector<std::vector<int>>&, std::pair<int,int>)` |
| Java | `Main` 클래스의 `public static boolean sol(int[][], int[])` |
| JavaScript | `function sol(matrix, target)` 또는 CommonJS export |
| TypeScript | `export function sol(matrix: number[][], target: [number,number]): boolean` |
| C# | `Solution` 클래스의 `public static bool Sol(int[][], int[])` |
| Go | `package main`의 `func sol(matrix [][]int, target [2]int) bool` |
| Rust | `fn sol(matrix: Vec<Vec<i32>>, target: (usize,usize)) -> bool` |
| Kotlin | `fun sol(matrix: Array<IntArray>, target: Pair<Int,Int>): Boolean` |
| Ruby | `def sol(matrix, target)` |
| LLVM IR | `define i1 @sol(ptr %matrix, i32 %row, i32 %col)` (`ptr`: 행 우선 `i32[225]`) |
| Pascal | `function sol(const matrix: TMatrix; const target: TTarget): Boolean;` 함수 조각 |
| PHP | `<?php function sol(array $matrix, array $target): bool { ... }` |
| Dart | `bool sol(List<List<int>> matrix, List<int> target) { ... }` |

Pascal FUNCTION의 `TMatrix = array[0..14,0..14] of LongInt`와 `TTarget = array[0..1] of LongInt`는
하네스가 선언합니다. 전체 `program` 대신 함수 선언·본문만 제출하고 `Result`에 불리언을 대입합니다.
엄랭은 함수 호출 규약이 없으므로 STDIN만 지원합니다. SQL은 SQL 전용 문제에서만 지원합니다.
함수형 어댑터는 단일 파일을 고정된
컴파일·실행 명령으로 처리하며 제출자가 빌드 옵션이나 파일 경로를 선택할 수 없습니다.
- Docker 네트워크 없음, 읽기 전용 루트, 권한 제거, 비특권 사용자, 메모리·CPU·프로세스·출력 제한을 적용합니다.
- 컴파일은 제출당 한 번, 최대 CPU 60초/벽시계 65초/메모리 1GiB를 사용합니다.
  컴파일 실패·컴파일 제한 초과는 COMPILATION_ERROR, Docker 준비 실패는 SYSTEM_ERROR입니다.
- 산출물은 256MiB tmpfs 볼륨에만 저장하고 매 케이스의 새 컨테이너에는 읽기 전용으로 제공합니다.
  컴파일 임시 공간은256MiB, 실행 임시 공간은 일반32MiB·범용 함수96MiB이며 모두 noexec/nosuid입니다.
  컨테이너당 프로세스/스레드 제한은 JVM/.NET을 고려해 128개입니다. stderr/일반 stdout은 64KiB,
  범용 함수 stdout만 16MiB까지 보관합니다. 수동 테스트 응답의 실제 출력은 여전히 64KiB입니다.
  정답은 어떤 컨테이너에도 전달하지 않습니다. 메모리 제한에는 런타임 자체의 메모리도 포함됩니다.
- 정상 종료 시 컴파일 컨테이너/볼륨/소스를 정리합니다. 워커 비정상 종료 시 유지 컨테이너는
  30분 후 종료하지만 볼륨 메타데이터·로컬 소스가 남을 수 있으므로 운영 정리 정책이 필요합니다.
- 실제 실행은 컨테이너 내부에서 문제의 밀리초 벽시계 제한으로 종료하며 CPU 제한도 보조로
  적용합니다. 결과의 `execution_time_ms`는 Docker 기동 비용을 포함하므로 사용자 코드만의
  정밀 실행 시간으로 해석하면 안 됩니다.
- 메모리 초과/종료 신호의 세부 분류와 실제 최대 메모리 측정은 향후 개선 대상입니다.
- 활성 워커당 동시 제출 1개, 사용자당 대기/진행 최대 5개입니다.
- 제출 원문은 DB `submissions.source_code`에 공백·개행·유니코드 정규화 없이 보존합니다. 빈 코드와 UTF-8 64KiB 초과는
  API에서 거절하며 DB도 `OCTET_LENGTH` 제약으로 빈 원문·초과 저장을 막습니다. 잘라서 저장하지 않습니다.
- 동일 코드 재제출도 새 제출 ID·접수 횟수를 남깁니다. 워커는 같은 사용자·문제·언어·일반/동일 시험 범위에서
  원문 문자와 UTF-8 바이트가 완전히 같고 실제 Docker 이미지 ID·판정기 바이트코드·테스트·시간/메모리·ABI까지
  같을 때만 완료 판정을 복제합니다. 해시만 일치해서 재사용하지 않으며 QUEUED·RUNNING·SYSTEM_ERROR나
  불완전 결과는 제외합니다. 접근 권한을 다시 확인하고 시험 종료/권한 취소 시에는 원래 격리 채점으로 진행합니다.
  재사용 결과는 상세의 `reusedFromSubmissionId`로 구분하며 케이스 결과와 당시 소요 시간도 보존합니다.
- 채점 중 별도 스레드에서 30초마다 토큰 조건부 heartbeat를 갱신합니다. heartbeat가 20분 이상
  갱신되지 않은 작업은 다음 claim에서 재큐잉하며 총 3회 실행도 중단되면 SYSTEM_ERROR로 마무리합니다.
  재할당 때 새 토큰을 발급해 이전 워커의 결과와 통계 반영을 막습니다. 정상 오답·실행 오류는
  자동 재시도하지 않습니다. heartbeat가 없는 구 작업은 claimed_at·submitted_at을 기준으로 복구합니다.
- 정답 제출 횟수는 모든 정답 제출을 세고, 사용자 해결 수는 같은 문제를 한 번만 셉니다.
- 일반 문제를 처음 해결하면 배점을 한 번 받습니다. INITIATE 5는 10점이며 한 단계 어려워질 때마다 10점씩 늘어 ABSOLUTE 1은 350점입니다.
- 승급에 필요한 추가 점수는 현재 세부 등급 문제 배점의 10배입니다. INITIATE 4는 누적 100점, SKILLED 5는 1,500점, ABSOLUTE 1은 59,500점에서 시작합니다. 프로필에서 다음 승급까지 남은 점수를 확인할 수 있습니다.

## 기존 DB 마이그레이션

PostgreSQL 초기 스키마는 **`src/main/resources/db/migration/V1__postgresql_schema.sql`**입니다.
기존 MySQL V1–V22의 최종 35개 테이블, 제약·인덱스·시스템 그룹 보호 트리거와 선택적 체인 레이저 시드 함수까지 통합했습니다.
입문·알고리즘 문제의 JSON 카탈로그는 문제 데이터의 원본이므로 유지합니다. 체인 레이저 SQL은 별도 파일로 복제하지 않습니다.

- Flyway는 새 PostgreSQL DB에 V1~V11을 순서대로 적용하며, 기존 DB에서는 누락된 다음 버전부터 진행합니다. 약관 시행일은 해당 판본으로 운영 웹이 처음 정상 기동한 날의 한국 날짜로 기록됩니다.
  SQL에는 비밀번호·CREATE DATABASE·실사용자 데이터가 없습니다.
- SQL 적용만으로 문제를 무조건 공개하지 않습니다. Java의 기존 `curriculum.level0.enabled`/`demo.seed` 설정이 시드 함수를 선택적으로 호출합니다.
- PostgreSQL은 identity PK, JSONB, BOOLEAN, UTC `TIMESTAMP(6)`와 `ON CONFLICT`/`RETURNING`을 사용합니다.
  제출 원문은 TEXT와 UTF-8 바이트 제약으로 보존하며, 판정 재사용에는 해시와 실제 원문을 모두 비교합니다.
- 대소문자 중복은 `lower()` 고유 인덱스로 막습니다. 이전 MySQL의 악센트 무시 규칙과 완전히 같지는 않습니다.
  PostgreSQL TEXT/JSONB는 U+0000 문자를 허용하지 않으므로, 실제 자료 이관 전에 해당 문자와 대소문자·제목 충돌을 별도 조사해야 합니다.
- **기존 MySQL DB에 이 V1을 적용하거나 Flyway 이력을 덮어쓰지 마세요.** MySQL 데이터 디렉터리를 PostgreSQL 볼륨으로 마운트해도 안 됩니다.
  실제 계정·제출·문제·수정 이력 이관은 원본 백업 → 새 PostgreSQL DB → 타입/ID·시퀀스/UTC/JSON 변환 → 건수·FK·인증·채점 검증 → 승인된 서비스 전환 순서의 별도 작업입니다.
  이번 코드 전환은 기존 MySQL 서비스·데이터·비밀번호 파일을 자동 변환하거나 삭제하지 않습니다.
- 기존 SQL 23개는 로컬 `.local/verification/postgresql-source-backup/`에 원문 그대로 보존했습니다. Git 이력도 보존됩니다.
  Gradle은 삭제된 예전 SQL 생성물을 정리해 JAR에 현재 PostgreSQL 마이그레이션만 넣습니다.

Flyway 기본값은 기존 DB 자동 변경 방지를 위해 꺼져 있고 local/prod/test에서 켜집니다. `baseline-on-migrate=false`를 유지합니다.
이미 사용 중인 PostgreSQL V1의 체크섬은 승인 없이 재작성하거나 repair하지 않습니다.

## Neon PostgreSQL 연결

Neon CLI로 연결한 브랜치에서 아래 명령을 실행하면 PostgreSQL 접속 정보가 `.env.local`에 저장됩니다.

```bash
neon env pull --service postgres --file .env.local
```

Spring의 `neon` 프로필은 `DATABASE_URL`을 앱 연결에 사용하고, Flyway를 켰을 때는 같은 DB의
`DATABASE_URL_UNPOOLED`를 마이그레이션에 사용합니다. 각 키는 프로세스 환경의 값을 우선 읽고,
값이 없으면 작업 디렉터리의 `.env.local`에서 읽습니다. JDBC 연결은 TLS 인증서와 호스트를 검증합니다.
`./run.sh`는 개발용 로컬 PostgreSQL을 사용합니다. `.env.local`은 Git과 Docker 빌드 컨텍스트에서 제외합니다.

기존 스키마가 준비된 개발 브랜치에 연결해 로컬에서 화면을 확인하려면 다음 명령을 사용하세요.

```bash
./gradlew bootRun --args='--spring.profiles.active=neon --server.address=127.0.0.1 --spring.flyway.enabled=false --curriculum.level0.enabled=false --demo.seed=false'
```

### 기존 Neon DB에 랭크 점수 적용

V2까지 적용한 DB는 소유자 계정으로 [랭크 점수 업그레이드 SQL](deploy/postgres/upgrade-v3-rank-points.sql) 전체를 실행하세요. 기존 일반 해결 기록에 현재 문제 난이도의 배점을 부여하고 Flyway V3 이력을 함께 기록합니다. 이후의 적립 점수는 첫 해결 시점의 배점을 보존합니다. Flyway가 V3까지 자동 적용한 DB는 이미 업그레이드된 상태입니다.

웹 시작 로그에 `function "cobweb_rank_tiers" already exists`가 나오고 Flyway 이력이 V2에서 끝나면 [V3 이력 복구 SQL](deploy/postgres/reconcile-v3-rank-points.sql)을 사용하세요. PostgreSQL 18에서 기존 스키마, 채점 권한, 적립 점수와 등급이 정식 V3와 일치할 때만 누락된 이력 한 행을 추가합니다.

### Neon SQL Editor에서 초기화

새 DB를 한 번에 준비하려면 [neon-bootstrap.sql](deploy/postgres/neon-bootstrap.sql)을 사용합니다.
Neon SQL Editor에서 운영 브랜치, Cobweb용 DB, DB 소유자 역할을 선택하고 파일 전체를 한 번 실행합니다.
스키마, 기본 그룹, Flyway 이력 11개, 채점용 권한을 한 트랜잭션으로 설정합니다.
기존 Cobweb 테이블이나 동명의 채점 역할이 있으면 실행을 중단합니다.
웹이 첫 기동 시 Flyway 이력을 확인하고 기본 과정 450문제와 체인 레이저를 등록합니다.

### Cloudflare Containers 배포

웹은 `cobweb.kr`에 연결하고 채점기는 공개 URL 없이 같은 Neon DB의 큐를 처리합니다.
Workers Paid와 Cloudflare에서 활성화된 `cobweb.kr` 영역이 필요합니다. Google OAuth를 사용하면
`https://cobweb.kr/api/auth/oauth/google/callback`을 Google에 등록합니다.

채점기 전용 DB 로그인은 SQL로 만든 뒤 초기화 파일이 만든 권한 역할을 부여합니다.
Neon Console/API의 기본 관리 역할에는 추가 권한이 포함될 수 있습니다.
아래에서 비밀번호를 바꿔 실행하거나, 비밀번호는 psql의 `\password cobweb_judge_login`으로 설정합니다.
해당 로그인으로 같은 DB의 풀링 연결을 준비하세요. [Neon 역할 안내](https://neon.com/docs/manage/roles)

```sql
CREATE ROLE cobweb_judge_login LOGIN PASSWORD '<generated-password>';
GRANT cobweb_judge_runtime TO cobweb_judge_login;
```

저장소 밖에 권한을 제한한 두 개의 Secret 파일을 준비합니다. 각 파일은 JSON 또는 dotenv 형식입니다.

| Worker | 필수 Secret | 사용할 기능에 따라 추가 |
| --- | --- | --- |
| `cobweb-web` | 웹용 `DATABASE_URL`(풀링), 스키마 소유자의 `DATABASE_URL_UNPOOLED`(직접), `JWT_SECRET` | Google OAuth `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, 이메일 인증 `MAIL_USERNAME`, `MAIL_PASSWORD`, Naver/GitHub OAuth, OpenAI |
| `cobweb-judge` | 채점 전용 로그인의 `DATABASE_URL`(풀링), 웹과 별개인 32바이트 이상의 `JWT_SECRET` | |

기존 Neon DB와 두 Worker의 Secret이 구성된 운영 환경은 저장소 루트에서 다음 한 명령으로 업데이트합니다. Node 24, JDK 21, 실행 중인 Docker 및 해당 Cloudflare 계정의 Wrangler 로그인이 필요합니다.

```bash
./deploy/cloudflare/release.sh
```

이 명령은 JAR과 AMD64 채점 이미지 준비 후 웹을 배포합니다. 새 웹 컨테이너가 시작될 때 Flyway가 Neon 직접 연결로 보류 중인 마이그레이션을 적용합니다. `https://cobweb.kr/api/ready`에서 이번 배포의 버전 태그와 준비 완료를 확인한 뒤 같은 JAR의 채점기를 배포합니다. 실패한 단계에서 중단되며, 원인을 해결한 다음 같은 명령을 다시 실행할 수 있습니다.

`./deploy/cloudflare/release.sh --dry-run`은 DB와 운영 Worker에 쓰지 않고 빌드와 Wrangler 패키징을 검사합니다. 최초 배포 또는 Secret 변경이 필요한 경우에는 `COBWEB_WEB_SECRETS_FILE`과 `COBWEB_JUDGE_SECRETS_FILE`에 각 파일 경로를 지정합니다. 기존 운영 DB 업데이트에는 신규 설치용 `neon-bootstrap.sql`을 다시 실행할 필요가 없습니다.

채점기는 격리 검사를 통과한 뒤 실행되고 매분 예약 호출로 유지됩니다. 실제 Cloudflare에 올린 뒤
채점 로그에서 `Nested sandbox checks passed.`를 확인하고 정상 코드로 한 번 채점합니다.
예약 호출이 유지되는 동안 채점 인스턴스의 메모리·디스크 요금이 계속 발생합니다.
[Cloudflare Containers 요금](https://developers.cloudflare.com/containers/platform/pricing/)

## 배포

검증 환경에서 `DOCKER_JUDGE_TEST=true ./gradlew build`를 완료하고, 두 호스트에 동일 버전의
저장소와 빌드된 `build/libs/*-SNAPSHOT.jar`을 준비합니다. 공개 웹 호스트에서는 `.env.example`을
바탕으로 `.env`를 만들고 `SITE_DOMAIN=cobweb.kr`, DB_PASSWORD/POSTGRES_ADMIN_PASSWORD와 인증 환경변수를 설정한 뒤
`docker compose -f compose.prod.yaml build` 및 `docker compose -f compose.prod.yaml up -d`를 실행합니다.
`cobweb.kr` 등록기관에서 Cloudflare가 할당한 네임서버를 설정합니다. 영역이 활성화되면
Cloudflare DNS에서 루트(`@`)의 `A` 레코드를 웹 호스트 공인 IPv4에 연결합니다.
80/443 접근을 허용하고, 처음에는 DNS only 상태에서 Caddy의 `https://cobweb.kr` 인증서를 확인합니다.
이후 레코드를 Proxied로 전환하고 SSL/TLS 모드를 Full (strict)로 설정합니다.
Google OAuth 클라이언트에는 `https://cobweb.kr/api/auth/oauth/google/callback`을 등록합니다.
웹 컨테이너에는 Docker 소켓을 제공하지 않습니다.

채점은 **별도 전용 호스트**에서만 `compose.worker.yaml`로 실행합니다. 먼저 웹 호스트에서
Flyway 마이그레이션을 완료하고, 워커 호스트에서 `docker build -t cobweb-languages:local judge`,
`docker compose -f compose.worker.yaml build`, `docker compose -f compose.worker.yaml up -d`를 순서대로
실행합니다. 워커 Compose에는 PostgreSQL이나 공개 포트가 없고, 웹 앱과 **동일한 DB**를 가리키는
WORKER_DB_URL/WORKER_DB_USERNAME/WORKER_DB_PASSWORD가 필수입니다. 워커는 마이그레이션을 수행하지 않습니다.

기본 `compose.prod.yaml`의 PostgreSQL은 호스트 포트를 열지 않으므로, `WORKER_DB_URL`만 적는다고
원격 워커가 연결되지는 않습니다. 운영자가 사설 DB 엔드포인트 또는 보호된 터널을 준비해야 합니다.
웹 호스트의 PostgreSQL을 직접 연결할 경우에도 사설 인터페이스에만 바인드하는 운영별 Compose override와
워커 호스트 IP만 허용하는 방화벽 규칙을 별도로 적용하세요. 공용 인터페이스의 5432 포트는 열지 않습니다.
직접 JDBC 연결에는 인증서 체인과 DB 호스트 이름을 검증하는 TLS 설정(예: JDBC URL의
`sslmode=verify-full`과 신뢰할 CA)을 사용하고, 워커 전용 DB 계정에는 채점 큐·문제·결과 처리에
필요한 데이터 권한만 부여하며 DDL/관리자 권한은 주지 마세요. 연결 경로와 인증서, 방화벽, 동일 DB
접속을 실제 호스트에서 확인한 다음 워커를 기동해야 합니다. Docker 소켓은 호스트 관리자 권한에
준하므로 이 호스트에 공개 앱을 함께 두지 말고 Docker/커널 패치와 작업공간 정리·모니터링을 유지하세요.
DB 백업·복구, 관측 및 부하 시험은 운영 환경에서 추가로 준비해야 합니다.
CI의 전체 검사도 PostgreSQL과 다중 언어 채점 이미지를 준비한 뒤 `DOCKER_JUDGE_TEST=true ./gradlew clean build`를 실행합니다.
