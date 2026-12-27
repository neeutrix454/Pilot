# Pilot TV

Pilot do Mi Boxa (i innych urządzeń z Android TV / Google TV) przez Wi-Fi. Działa na Androidzie 8–17.
Przycisk „Samsung” otwiera oficjalną aplikację SmartThings.
Bez reklam i konta. To niezależna aplikacja, niezwiązana z Xiaomi, Google ani Samsungiem.

## Budowanie APK na GitHubie

1. Wgraj zawartość tego folderu do głównego katalogu repozytorium, razem z `.github`.
2. Budowanie ruszy samo. Postęp widać w zakładce **Actions**.
3. Gotowy plik `PilotMiBox.apk` znajdziesz w **Releases**.

## Pierwsze uruchomienie

1. Telefon i urządzenie muszą być w tej samej sieci Wi-Fi.
2. Na Androidzie 17 zezwól na dostęp do urządzeń w pobliżu / sieci lokalnej.
3. Wybierz urządzenie z listy albo wpisz jego adres IP.
4. Przepisz 6-znakowy kod z telewizora.

Mi Box musi mieć usługę **Android TV Remote Service** w wersji 5 lub nowszej
(Ustawienia → Aplikacje → Pokaż wszystkie → Android TV Remote Service).

## Podpis

`app/debug.keystore` to klucz testowy ze znanym hasłem. Dzięki niemu nowe wersje instalują się
na stare. Do własnego użytku wystarczy, ale nie używaj go do publikacji w Google Play.
