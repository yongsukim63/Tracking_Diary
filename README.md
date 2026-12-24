# Tracking_Diary

GPX 파일을 읽어 달력에 일기로 남기는 데스크톱 앱입니다. (Java 17 / Maven / Swing)

## 빌드 및 실행

```bash
mvn package
java -jar target/tracking-diary-0.1.0-SNAPSHOT.jar
```

## 사용법

- **GPX 불러오기** 버튼을 누르거나 창에 파일을 끌어다 놓으면, 기록이 시작된 날짜(PC 시간대 기준)에 경로와 일기 초안이 추가됩니다.
- 초안은 산행일, 산행시간, 산행지, 거리, 발자취를 채운 산행기 양식입니다. 산행자와 신발은 직접 적습니다.
- 발자취는 GPX에 저장된 웨이포인트 이름을 지나간 순서대로 이은 것입니다. 웨이포인트가 없으면 비워 둡니다.
- 시간 정보가 없는 GPX는 달력에서 선택해 둔 날짜에 기록됩니다.
- 달력의 경로 그림이나 오른쪽의 GPX 기록을 클릭하면 창 전체에 지도가 열리고 궤적이 그려집니다. 끌어서 옮기고 휠로 확대/축소하며, `Esc`로 달력에 돌아갑니다.
- 지도에는 GPX에 저장된 지점(웨이포인트)이 이름과 함께 표시됩니다. 저장된 지점이 없는 기록은 1km마다(30km가 넘으면 5km마다) 거리를 표시합니다.
- 지도 아래에는 이동 거리에 따른 고도와 속도 그래프가 나옵니다. 그래프나 지도의 경로에 마우스를 올리면 같은 지점이 양쪽에 표시되고 지도 커서에는 시각이, 고도와 속도 그래프 커서에는 각각 고도와 속도가 나옵니다. 속도는 앞뒤 30초를 평균 낸 값입니다.
- 일기는 자유롭게 고칠 수 있고 자동으로 저장됩니다.

## 지도

지도 화면 오른쪽 위의 **지도** 메뉴에서 고릅니다. 모두 OpenStreetMap 자료로 만든 공개 지도이며 API 키가 필요 없습니다.

| 지도 | 특징 |
|---|---|
| [OpenFreeMap](https://openfreemap.org) (기본) | 봉우리와 고개 이름이 가장 자세함. 등산로는 확대하면 나옴 |
| [OpenStreetMap 공식](https://operations.osmfoundation.org/policies/vector/) | 수정 내용이 빨리 반영됨. 봉우리 이름은 없음 |
| [VersaTiles](https://versatiles.org) | 등산로가 넓은 화면에서도 보임. 봉우리 이름 포함 |
| [OpenStreetMap US](https://tiles.openstreetmap.us) | 비상업적 소량 사용만 무료 |
| [OpenTopoMap](https://opentopomap.org) | 등고선과 음영이 그려진 등산용 지형도. 그림으로 제공되어 글자 크기는 바뀌지 않음 |

같은 메뉴에서 등고선과 음영기복(VersaTiles 제공)을 겹칠 수 있습니다. 이미 그려져 있는 OpenTopoMap은 제외입니다.

### Mapsforge 지도 (오프라인)

지도 메뉴의 **Mapsforge 지도 파일(.map) 열기**에서 PC에 있는 지도를 고르면 인터넷 없이 바탕에 그립니다.

- 지도와 같은 폴더(하위 폴더 포함)의 렌더 테마(`.xml`)를 찾아, 지도의 길과 지형을 가장 잘 그리는 테마를 자동으로 고릅니다. 없으면 전에 쓰던 테마나 내장 테마를 씁니다.
- 테마와 테마 스타일(등산, 계절 등)은 같은 메뉴에서 바꿀 수 있습니다. 테마가 쓰는 그림 폴더(`symbols` 등)는 테마 파일 옆에 있어야 합니다. zip으로 묶인 테마는 먼저 풀어 주세요.

### 네이버 지도, 카카오맵

두 지도는 직접 발급받은 키와 웹용 공식 SDK로만 쓸 수 있어, 메뉴에서 고르면 브라우저에 지도와 궤적이 열립니다.
처음 한 번 **네이버·카카오 API 키 설정**에 키를 넣어 주세요.

- 네이버: [네이버 클라우드](https://console.ncloud.com)의 Maps에서 Application을 등록합니다. Dynamic Map을 선택하고 Web 서비스 URL에 `http://localhost`를 넣은 뒤 Client ID를 복사합니다.
- 카카오: [카카오 개발자](https://developers.kakao.com)에서 앱을 만들고 카카오맵 사용 설정을 켭니다. JavaScript 키의 JavaScript SDK 도메인에 `http://localhost:8765`를 넣은 뒤 JavaScript 키를 복사합니다.

키는 저장 폴더의 `api-keys.properties`에 저장됩니다. 이용 한도와 요금은 각 회사 정책을 따릅니다.

### 개인정보

GPX 파일은 전송하지 않지만, 보고 있는 지역의 타일 번호는 지도 서버에 요청됩니다.
받은 지도는 저장 폴더의 `map-cache`에 보관하며 지워도 됩니다.

## 저장 위치

`사용자 홈/TrackingDiary/날짜/`에 `diary.txt`와 GPX 사본이 저장됩니다.
다른 폴더를 쓰려면 `java -Dtrackingdiary.home=경로 -jar ...`로 실행하세요.
