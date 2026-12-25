# PT2VHF Mesh Mapper

App Android que mapeia a cobertura de redes Meshtastic®. O celular fica conectado por Bluetooth ou cabo USB a um rádio Meshtastic, e cada pacote que o rádio ouve por LoRa vira um ponto no mapa, no lugar onde o celular estava. Por padrão o app só escuta; o modo ativo, opcional e desligado de fábrica, também faz o rádio transmitir sinais curtos de teste.

No primeiro uso, o app explica o que coleta e pede o aceite. Depois, a menos que você desligue o envio em Configurações, as medições vão para o mapa público em [pt2vhf.com/meshmapper](https://www.pt2vhf.com/meshmapper): local, hora, RSSI, SNR, preset, saltos, lugares onde nada foi ouvido e um código aleatório da instalação. Mensagens e identificação dos rádios não são enviadas.

## Versão nova

Ao abrir, e ao voltar para a tela depois de 12 horas, o app consulta `https://www.pt2vhf.com/update.php?product=meshmapper` e avisa se houver versão mais nova no Google Play. Sem internet, tenta de novo até conseguir, e as Configurações mostram o resultado. Uma cópia instalada por APK não é atualizada pelo Play, por causa da assinatura, então nela o aviso explica o que fazer em vez de abrir a loja. O app compara o `play.code` da resposta com o próprio versionCode. Só anuncie uma versão ali depois que os testadores puderem instalá-la. A biblioteca de atualização do Google não é software livre e não combina com a GPL do SDK do Meshtastic.

## Cobertura de todos

Depois do aceite, com o app na tela, o mapa também mostra as áreas do mapa público, atualizadas a cada minuto e sem contorno. As deste celular ficam por cima, com contorno. O app pede a `https://www.pt2vhf.com/meshmapper_data.php` só a região visível, arredondada para blocos de cerca de 5 km ou mais, sem medições nem o código da instalação. As cores usam o limite do LongFast, porque o mapa público não informa a configuração do rádio de cada área.

## Meu sinal e Minhas estatísticas

"Meu sinal" mostra a média dos últimos 15 minutos e o sinal de cada hora de hoje. "Minhas estatísticas" soma a área coberta, as recepções e quanto do trajeto teve sinal: o app guarda, só no celular, os quadrados de cerca de 550 m por onde passou com o rádio escutando, e conta os que tiveram alguma recepção.

O ruído de fundo, também em "Meu sinal", é uma estimativa: o RSSI de um pacote soma o sinal e o ruído, e o SNR diz a diferença entre eles. Só entram pacotes com SNR de até 5 dB, porque nos mais fortes o rádio deixa de medir bem essa diferença. Vale a mediana de cada hora. O firmware também mede o ruído, mas só a cada 15 minutos e com um app lendo os pacotes.

## Histórico

Lista as 300 recepções mais recentes; tocar em uma mostra o lugar no mapa. "Exportar CSV" salva todas as medições do celular, inclusive os lugares onde nada foi ouvido, em um arquivo que você escolhe. Nada disso é enviado.

## Orientação do mapa

O botão com a letra N mantém o norte para cima ou faz o mapa girar no sentido do deslocamento. Parado, o mapa fica na última direção.

## Mapa escuro e sem internet

Em Configurações, "Baixar a região da tela" guarda o mapa em uso, claro ou escuro, para funcionar sem internet. O [OpenFreeMap](https://openfreemap.org/tos/) permite até 3.000 blocos e 50 MB por download, e o app recusa regiões maiores. Um download interrompido pelo fechamento do app é descartado.

## Durante o mapeamento

Desligados até você escolher, em Configurações: manter a tela ligada, som ao ouvir a rede (no máximo um a cada 10 segundos) e som ao perder o rádio. A tela também mostra a precisão do GPS e a bateria do rádio, lida do registro ou da telemetria do próprio rádio.

## Botões sobre o mapa

A engrenagem abre as Configurações. O botão de enquadrar mostra toda a área coberta, por este celular e pelo mapa público, e só aparece quando há cobertura; os lugares onde nada foi ouvido não contam. O de posição volta a acompanhar o celular.

## Tela de abertura

Aparece por 5 segundos quando o app abre, no estilo do PT2VHF SDR Tool. A conexão com o rádio e o mapa já começam por baixo dela. Voltar ao app durante um mapeamento não a mostra.

## Rádios conhecidos

O app guarda os rádios que já conectaram. Ao abrir, começa a mapear com o último usado; se ele não aparecer em 10 segundos, usa o próximo que estiver por perto. Um rádio escolhido pela primeira vez é tentado sozinho. Um rádio conectado para de se anunciar no Bluetooth, então a lista de escolha junta à busca os que este celular já tem conectados, por qualquer app, ou pareados. A engrenagem sobre o mapa abre as Configurações, onde dá para trocar de rádio, mesmo durante o mapeamento, e esquecer os que não usa mais. O botão Voltar pergunta antes de sair, e sair encerra o mapeamento.

## Uso junto com o app oficial

O app oficial não repassa os pacotes a outros apps, e um pacote lido por um app não chega ao outro. Por isso, o app escuta só o registro de depuração do rádio, que vai para todos os apps conectados e traz RSSI e SNR de cada pacote ouvido.

- Na primeira vez com cada rádio, com o app oficial desconectado, ele lê o número do nó e o preset LoRa e liga `security.debug_log_api_enabled`. O rádio reinicia uma vez.
- Depois disso, nunca lê `fromradio`, então os dois podem ficar conectados. Só escreve em `toradio` no modo ativo, para mandar o sinal de teste.
- Quando o preset LoRa muda com o app conectado, ele percebe pelo registro. Se mudar com o app fechado, escolha o rádio de novo em "Procurar outro rádio", nas Configurações, com o app oficial desconectado.
- Se o rádio recusar a opção ou passar 2 minutos sem mandar o registro (firmware compilado com `DEBUG_MUTE`, por exemplo), o app lê os pacotes direto e precisa do rádio só para ele.

## Modo ativo

Desligado de fábrica, com aviso próprio ao ligar. O rádio transmite uma telemetria vazia (`TELEMETRY_APP`, só com a hora) para todos, no canal principal, com `hop_limit` 1. Quem a ouve a repete uma vez, e ouvir essa repetição prova que o rádio foi ouvido ali: o mapa marca o lugar com um ponto branco. A falta de repetição não prova nada, por isso não marca nada.

- Um traceroute para todos com `hop_limit` 0 não seria repetido, mas cada vizinho responderia, e até o firmware 2.7 as respostas saem com o limite de saltos padrão e correm pela rede.
- No máximo um sinal por minuto, e 100 vezes o tempo que o rádio levou para transmitir o anterior, para ficar abaixo de 1% do tempo nos presets lentos.
- Só depois de andar 100 m, em quadrados de cerca de 220 m sem resposta anterior e ainda não tentados neste mapeamento.
- Espera quando o canal esteve ocupado em 25% ou mais do último minuto, somando os tempos que o rádio escreve no registro. Os limites do próprio firmware continuam valendo.
- Precisa do registro do rádio. Ser ouvido ou não fica só no celular; a repetição em si é uma recepção como as outras e vai ao mapa público como sinal repetido.

## Áreas privadas

Círculos criados em Configurações, no centro do mapa. Dentro deles o app não grava recepções, silêncios nem trajeto, não envia e não transmite. O lugar das áreas fica só no celular.

## Cabo USB

Com um adaptador OTG, o app usa o rádio assim que ele é ligado no cabo, sem precisar escolher, e o Android pede autorização. Enquanto um app usa o cabo, e por até 15 minutos depois, o firmware do ESP32 mantém o Bluetooth do rádio desligado. O cabo leva o registro e os pacotes; o registro é usado quando existe. O acesso às portas seriais vem da [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) 3.12.0 (MIT), copiada sem mudanças em `usbserial`, porque ela só é publicada no JitPack.

## O que conta como cobertura

- Pacotes ouvidos por LoRa nos últimos 30 segundos. Ficam de fora os que vieram por MQTT, os do próprio rádio e os 15 segundos logo após a conexão, quando o rádio entrega o que tinha guardado. Quando um pacote não é marcado, a tela mostra o motivo.
- Também contam os pacotes que um vizinho repetiu por rádio, porque o rádio ouviu o vizinho. O que passou por MQTT em algum ponto do caminho fica de fora, mesmo repetido por rádio.
- Cada leitura leva o preset LoRa do rádio, para o mapa não misturar redes que não se ouvem, e quantas vezes o pacote foi repetido, quando dá para saber.
- "Nada ouvido" aparece onde o celular ficou 10 minutos, num raio de 75 m, com rádio conectado e GPS bom, sem o rádio receber nenhum pacote. Como os nós transmitem pouco, isso sugere falta de cobertura, mas não prova.
- Posição de GPS com até 15 segundos e precisão de 50 m ou melhor.
- Cada círculo fica centrado onde o pacote foi ouvido, um para cada trecho de cerca de 55 m. O tamanho dele não indica o alcance do rádio. A cor mostra a melhor folga do SNR sobre o mínimo que o rádio decodifica com o preset em uso: vermelho abaixo de 5 dB, amarelo de 5 a 12 dB, verde a partir de 12 dB. "Cores para daltônicos", em Configurações, troca verde, amarelo e vermelho por azul, amarelo-escuro e roxo-avermelhado.

## Compilar

JDK 17 ou mais novo e Android SDK:

    ./gradlew :app:assembleDebug
    ./gradlew :core:test :app:testDebugUnitTest

Para instalar sem o Google Play, `./gradlew :app:assembleRelease -PsplitApks` gera um APK pequeno para cada tipo de processador.

- `core`: regras de cobertura, grade do mapa e formato de envio, sem Android.
- `usbserial`: portas seriais por USB, de terceiros.
- `app`: conexão com o rádio, GPS, banco local, envio e tela.

Meshtastic® é marca registrada da Meshtastic LLC. Este app não é afiliado nem endossado pelo projeto Meshtastic.

Alguns recursos foram inspirados no [MeshMapper](https://github.com/MeshMapper), que faz algo parecido para redes MeshCore. Nenhum código dele é usado aqui.
