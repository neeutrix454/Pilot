# Pilot TV

Pilot do Mi Boxa (i innych urządzeń z Android TV / Google TV) oraz telewizorów Samsung. Działa na Androidzie 8–17.
Bez reklam i konta. To niezależna aplikacja, niezwiązana z Xiaomi, Google ani Samsungiem.

| Urządzenie | Połączenie |
|---|---|
| Mi Box, Android TV, Google TV | Wi-Fi |
| Samsung od 2016 r. (Tizen) | Wi-Fi |
| Samsung, także starszy | podczerwień, jeśli telefon ma nadajnik |

Samsungi z lat 2014–2015 używają innego, szyfrowanego protokołu i działają tylko na podczerwień.

## Budowanie APK na GitHubie

1. Wgraj zawartość tego folderu do głównego katalogu repozytorium, razem z `.github`.
2. Budowanie ruszy samo. Postęp widać w zakładce **Actions**.
3. Gotowy plik `PilotMiBox.apk` znajdziesz w **Releases**.

## Pierwsze uruchomienie

1. Telefon i urządzenie muszą być w tej samej sieci Wi-Fi.
2. Na Androidzie 17 zezwól na dostęp do urządzeń w pobliżu / sieci lokalnej.
3. Wybierz urządzenie z listy albo wpisz jego adres IP.
4. Mi Box: przepisz 6-znakowy kod z telewizora. Samsung: wybierz „Zezwól” na telewizorze.

Włączanie Samsunga przez Wi-Fi wymaga w telewizorze włączonej opcji uruchamiania urządzeniem mobilnym (Power On with Mobile).

Mi Box musi mieć usługę **Android TV Remote Service** w wersji 5 lub nowszej
(Ustawienia → Aplikacje → Pokaż wszystkie → Android TV Remote Service).

## Podpis

`app/debug.keystore` to klucz testowy ze znanym hasłem. Dzięki niemu nowe wersje instalują się
na stare. Do własnego użytku wystarczy, ale nie używaj go do publikacji w Google Play.
