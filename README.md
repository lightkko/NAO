# 나오 (NAO AI)

폰 안에서 인터넷 서버 없이 돌아가는 나만의 AI 비서.

- 두뇌: Gemma 4 E4B (LiteRT-LM, 폰 GPU 사용, 안 되면 CPU)
- 처음 실행할 때 모델(약 3.7GB)을 한 번 받음
- 기본 설정: 이름은 나오, 한국어만, 이모지 없음, 모르면 모른다고 하기
- 이상한 외국 글자는 자동으로 걸러냄

## APK 받기
GitHub의 Releases 메뉴에서 가장 최근 `NAO-0.1.x.apk`를 받아 설치.

## 빌드
main에 올리면 GitHub Actions가 APK를 만들어 Releases에 올림. 서명 키는 암호화된 `keystore/nao.jks.enc`로만 들어 있고, 저장소 Secrets의 `NAO_SIGNING_PASSWORD`로 풀어서 서명함.

## 진행 단계
1. 채팅 앱 (지금)
2. 이름과 성격, 대화 기록 저장
3. 기억
4. 내장 브라우저
5. 브라우저 조작
6. 안전 장치
7. 컴퓨터 연결

## 글꼴
앱 글꼴은 프리텐다드(Pretendard)와 고운바탕(Gowun Batang, 자주 쓰는 한글 2350자만 남긴 판), 둘 다 SIL Open Font License 1.1. 라이선스: app/src/main/assets/fonts/ 안의 *-LICENSE.txt

Claude(AI)가 작성함
