# PT2VHF Mesh Mapper

App Android que mapeia a cobertura de redes Meshtastic® de forma passiva. O celular fica conectado por Bluetooth a um rádio Meshtastic, e cada pacote que o rádio ouve por LoRa vira um ponto no mapa, no lugar onde o celular estava. O app não envia nada para a rede.

Se você autorizar, as medições vão para o mapa público em [pt2vhf.com/meshmapper](https://www.pt2vhf.com/meshmapper): local, hora, RSSI, SNR e um código aleatório da instalação. Mensagens e identificação dos rádios não são enviadas.

## O que conta como cobertura

- Pacotes ouvidos por LoRa nos últimos 30 segundos. Ficam de fora os que vieram por MQTT, os do próprio rádio e os 15 segundos logo após a conexão, quando o rádio entrega o que tinha guardado.
- Posição de GPS com até 15 segundos e precisão de 50 m ou melhor.
- A cor de cada quadrado (cerca de 55 m) mostra a melhor folga do SNR sobre o mínimo que o rádio decodifica com o preset em uso: vermelho abaixo de 5 dB, amarelo de 5 a 12 dB, verde a partir de 12 dB.

## Compilar

JDK 17 ou mais novo e Android SDK:

    ./gradlew :app:assembleDebug
    ./gradlew :core:test :app:testDebugUnitTest

- `core`: regras de cobertura, grade do mapa e formato de envio, sem Android.
- `app`: conexão com o rádio, GPS, banco local, envio e tela.

Meshtastic® é marca registrada da Meshtastic LLC. Este app não é afiliado nem endossado pelo projeto Meshtastic.
