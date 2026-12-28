# 내장 서드파티 라이브러리의 라이선스

## 목적

설치된 제품에 들어 있는 다른 프로젝트의 부분과 그 라이선스 글을 설치 폴더에서 찾을 수 있게 한다.
JDBC 드라이버의 조사와 내장 결정은 [driver-licenses.md](driver-licenses.md)에 있다. 이 문서는 법률 자문이 아니다.

## 구조

| 파일(저장소) | 설치 폴더 | 내용 |
|---|---|---|
| `NOTICE` | `NOTICE` | 출처 고지와 내장한 부분의 목록: 이름, 버전, 라이선스, 주소, 글이 있는 곳 |
| `LICENSE.md` | `LICENSE.md` | Chromite의 라이선스(Apache License 2.0) |
| `docs/root/licenses/third-party/` | `licenses/third-party/` | 라이브러리의 jar에 글이 없을 때 프로젝트 저장소에서 가져온 글 |
| `docs/root/licenses/external/` | `licenses/external/` | 드라이버 정의가 가리키는 공통 글(Apache 2.0, LGPL 등). 목록도 이 글을 가리킨다 |
| `docs/root/licenses/*.txt`, `eclipse_license.html` | `licenses/` | 묶음별 글. `gis-license.txt`와 `poi-license.txt`는 첫머리에 어느 부분의 글인지 적는다 |

- 설치 폴더에 넣는 곳은 `features/com.seizia.chromite.swing.feature/build.properties`의 `root`다. macOS에서는 `Chromite.app/Contents/Eclipse/` 아래다.
- Windows 설치 프로그램은 제품 폴더의 최상위 이름으로 지울 목록(`files.nsh`)을 만들므로 `NOTICE`와 `LICENSE.md`도 업그레이드와 제거에서 지워진다
  ([distribution.md](distribution.md) "업그레이드(제자리)와 되돌리기").
- 내장 런타임의 글은 `jre/legal/`에 있다([runtime.md](runtime.md)).
- 앱에서는 Help > About Chromite의 링크 "서드파티 라이선스"(`AboutDialog`)가 설치 폴더의 `NOTICE`를 읽기 전용 창에 보인다. 파일이 없으면 찾은 경로를 알린다.

## 설계 결정과 이유

- **목록은 `NOTICE` 하나다.** 목록을 따로 두면 두 곳이 달라진다.
- **글은 그 버전의 태그에서 고치지 않고 가져온다.** 저작권 줄이 글 안에 있고 버전마다 다를 수 있다. 가져온 곳은 `NOTICE` 끝의 표에 적는다.
- **jar 안에 글이 있으면 다시 넣지 않는다.** 목록에 jar 안의 위치를 적는다.
- **앱이 `NOTICE`를 직접 보인다.** 확장자가 없는 파일은 Windows에 열 프로그램이 정해져 있지 않다. 인터넷도 필요 없다.
- **CTS(LGPL 3)는 묶음 폴더의 `lib/`에 따로 있는 jar다.** 목록에 쓴다는 사실, 소스 주소, LGPL 3과 GPL 3 글의 위치를 적는다.

## 라이브러리를 더하거나 바꿀 때

같은 커밋에서 한다.

1. 새 jar(묶음 안의 `lib/*.jar`와 jar 안에 든 다른 프로젝트의 코드·네이티브 라이브러리 포함)에 라이선스와 `NOTICE` 글이 있는지 본다.
2. 없으면 프로젝트의 저장소에서 넣는 버전의 태그에 있는 글을 `docs/root/licenses/third-party/`에 그대로 넣는다. 그 버전의 태그나 글이 없으면
   어디서 가져왔는지 `NOTICE` 끝의 표에 적는다. Apache License 2.0이고 `NOTICE` 파일이 없으면 `licenses/external/asl-2.0.txt`로 충분하다.
3. `NOTICE` 목록의 이름, 버전, 라이선스, 주소, 글의 위치를 고친다. EPL과 LGPL은 그 버전의 소스 주소를 적는다.
4. 라이브러리를 빼면 목록의 줄과 그 라이브러리만 쓰던 글을 지운다.

## upstream 대비 변경점

- `docs/root/licenses/third-party/` 추가, `NOTICE`와 `LICENSE.md`를 설치 폴더에 넣음, `openai-license.txt`(빈칸이 남은 MIT 양식, 가리키는 곳 없음) 삭제.

## 변경 이력

- 2026-12-28 처음 작성(작업 965, `chromite/task-965-third-party-licenses`): 글이 없던 ANTLR, JTS, CTS, wkg, curvesapi, libffi, ASM의 글과 sshj·junixsocket의
  `NOTICE`, EPL 2.0을 넣고 `NOTICE`에 목록을 더함. 두 제품(Windows x64, macOS arm64)의 폴더에 파일이 들어간 것을 확인함. 설치 프로그램은 실행하지 않았다.
  회귀 테스트는 실행하지 않았다.
- 2026-12-28 About 창에 목록을 여는 링크를 더함(작업 965, `chromite/task-965-about-licenses`). 회귀 테스트는 실행하지 않았다.
