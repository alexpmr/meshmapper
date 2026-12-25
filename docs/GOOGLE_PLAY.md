# Envio ao Google Play

O app é `com.pt2vhf.meshmapper`. O fluxo **AAB assinado para o Google Play** testa, compila, assina, confere e envia o pacote. Ninguém precisa subir arquivo.

## Lançar uma versão

1. Aumente `versionCode` e `versionName` em `app/build.gradle.kts`.
2. Escreva as novidades em `docs/play/novidades-pt-BR.txt` (até 500 caracteres).
3. Mescle na `main`. A mudança no `build.gradle.kts` inicia o envio ao teste interno.

Se a versão já está no teste interno, nada é enviado. Para o teste fechado, use **Actions → AAB assinado para o Google Play → Run workflow**, na `main`, com a faixa `alpha`. Com `nenhuma`, o fluxo só gera o pacote.

## Acessos

- **Assinatura:** os segredos `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` e `ANDROID_KEY_PASSWORD` guardam a chave de upload. O Google assina o app instalado com a chave dele. O Play só aceita a chave de upload registrada em **Assinatura de apps**.
- **Envio:** conta de serviço `play-publisher`, do projeto `sdr-tool-play`, sem arquivo de chave. O GitHub recebe um acesso temporário por OIDC pelo provedor `meshmapper` do pool `github`, que só aceita este repositório na `main`.
- **Play Console:** a conta vê este app e lança em faixas de teste. Ela não pode publicar em produção, e o script só aceita `internal` e `alpha`.
