# PT2VHF Mesh Mapper

App Android que mapeia a cobertura de redes Meshtastic® de forma passiva. O celular fica conectado por Bluetooth a um rádio Meshtastic, e cada pacote que o rádio ouve por LoRa vira um ponto no mapa, no lugar onde o celular estava. O app não envia nada para a rede.

Se você autorizar, as medições vão para o mapa público em [pt2vhf.com/meshmapper](https://www.pt2vhf.com/meshmapper): local, hora, RSSI, SNR e um código aleatório da instalação. Mensagens e identificação dos rádios não são enviadas.

## Rádios conhecidos

O app guarda os rádios que já conectaram. Ao abrir, começa a mapear com o último usado; se ele não aparecer em 10 segundos, usa o próximo que estiver por perto. Um rádio escolhido pela primeira vez é tentado sozinho. O botão Voltar pergunta antes de sair, e sair encerra o mapeamento.

## Uso junto com o app oficial

O app oficial não repassa os pacotes a outros apps, e um pacote lido por um app não chega ao outro. Por isso, com a opção "Usar junto com o app oficial", o app escuta só o registro de depuração do rádio, que vai para todos os apps conectados e traz RSSI e SNR de cada pacote ouvido.

- Na primeira vez, com o app oficial desconectado, ele lê o número do nó e o preset LoRa e liga `security.debug_log_api_enabled`. O rádio reinicia uma vez.
- Depois disso, nunca lê `fromradio` nem escreve em `toradio`, então os dois podem ficar conectados.
- Ao mudar o preset LoRa do rádio, desligue a opção de log no rádio e comece de novo, para o app refazer a preparação.
- Firmware compilado com `DEBUG_MUTE` não manda o registro.

Sem a opção, o app lê os pacotes direto e precisa do rádio só para ele.

## O que conta como cobertura

- Pacotes ouvidos por LoRa nos últimos 30 segundos. Ficam de fora os que vieram por MQTT, os do próprio rádio e os 15 segundos logo após a conexão, quando o rádio entrega o que tinha guardado. Quando um pacote não é marcado, a tela mostra o motivo.
- Posição de GPS com até 15 segundos e precisão de 50 m ou melhor.
- A cor de cada quadrado (cerca de 55 m) mostra a melhor folga do SNR sobre o mínimo que o rádio decodifica com o preset em uso: vermelho abaixo de 5 dB, amarelo de 5 a 12 dB, verde a partir de 12 dB.

## Compilar

JDK 17 ou mais novo e Android SDK:

    ./gradlew :app:assembleDebug
    ./gradlew :core:test :app:testDebugUnitTest

Para instalar sem o Google Play, `./gradlew :app:assembleRelease -PsplitApks` gera um APK pequeno para cada tipo de processador.

- `core`: regras de cobertura, grade do mapa e formato de envio, sem Android.
- `app`: conexão com o rádio, GPS, banco local, envio e tela.

Meshtastic® é marca registrada da Meshtastic LLC. Este app não é afiliado nem endossado pelo projeto Meshtastic.
