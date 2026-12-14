# Verificação dos sensores

## Indicadores no painel da API — 19/10/2026

Temperatura e pressão ausentes no hardware agora usam estimativas recentes do Open-Meteo nos registros normais e de queda. A pressão usa `surface_pressure` em hPa; velocidade continua vindo do GPS, com zero preservado quando medido. Leituras físicas têm prioridade. A previsão exige localização permitida e recente, validade de 15 minutos e distância de até 10 km; não participa do detector de quedas. A consulta ocorre em paralelo no serviço e é encerrada com a proteção.

Compilação e 14 testes unitários aprovados. Nove testes instrumentados passaram, incluindo consulta real do Open-Meteo com temperatura e pressão, JSON dos três campos nos dois tipos de registro, prioridade do hardware, expiração, permissão, velocidade zero e navegação. Os envios à API Socorro foram simulados; nenhum registro foi criado no site durante a validação. As limitações históricas abaixo sobre não usar dados meteorológicos no envio foram substituídas por esse comportamento.

## Aba Sensores — 14/10/2026

A terceira aba mantém Proteção e Ajustes e adiciona gráficos locais independentes do serviço. Foram verificados navegação, leituras do acelerômetro com a proteção pausada, interrupção dos gráficos ao sair, permissão de localização negada, histórico limitado a 30 segundos e lacunas para valores inválidos. O parser meteorológico preserva valores ausentes e o horário local. Uma consulta HTTPS real à Open-Meteo, com coordenadas públicas de São Paulo, retornou temperatura e cinco dias de previsão.

Validação: 13 testes unitários e 22 instrumentados aprovados em lotes, incluindo os testes existentes de proteção, alarmes e contrato da API. A execução inicial pelo Gradle encerrou antes de iniciar os casos no emulador; os APKs foram instalados e os testes executados diretamente pelo AndroidJUnitRunner. No lote de 19 casos de SafetyFlowTest, o teste de modo noturno falhou por falta de foco da janela e passou isoladamente, sem alterações na lógica de proteção. Os outros 18 casos passaram no lote; os três testes meteorológicos passaram juntos. O termômetro virtual foi estimulado e restaurado ao valor anterior. Não houve POST à API Socorro de produção.

Registros locais: `app/build/sensors-safety-tests.txt`, `app/build/sensors-night-mode-test.txt`, relatórios unitários e de lint em `app/build/reports`. Capturas da nova aba: `app/build/sensors-weather.png` e `app/build/sensors-charts.png`. Os testes meteorológicos normais usam JSON local; para repetir a consulta real, passe `-e liveWeather true` ao AndroidJUnitRunner. Capturas opcionais usam `-e captureSensors true`.

## Integração do anexo — 10/10/2026

| Sensor do anexo | Situação anterior | Integração atual |
|---|---|---|
| Acelerômetro | Já detectava impacto e imobilidade | Limites de sensibilidade, queda livre e cooldown preservados |
| Giroscópio | Não coletado | Coleta em rad/s; rotação brusca como apoio ao impacto e rotação baixa para confirmar repouso |
| Proximidade | Não coletado | Indício de aparelho coberto; exige observação adicional para impactos sem rotação/descida corroborante |
| Luminosidade | Não coletada | Leitura em lux e modo noturno automático com histerese, sem alterar o brilho global do aparelho |
| Barômetro | Pressão local e envio em hPa | Também estima variação de altitude em até 3 segundos como apoio ao detector |

Temperatura ambiente, localização, velocidade, alarmes e contrato da API continuam integrados. Os novos sinais são locais e opcionais. Não há identificação garantida de bolso/mochila, nem comprovação de ganho de precisão sem validação física com dados rotulados.

Testes unitários adicionais cobrem rotação durante o repouso, impacto com aparelho coberto, apoio de rotação/descida, sinais isolados sem impacto, dados ausentes/inválidos/antigos, janela barométrica e histerese de luz. Testes instrumentados verificam registro/coleta/limpeza pelo serviço, disponibilidade na interface e restauração do brilho em alertas e ao parar. Os resultados da execução atual ficam nos relatórios de build; os números abaixo registram a verificação histórica de 06/10.

Resultado de 10/10: APK compilado, análise estática sem erros, **12 testes unitários e 17 instrumentados aprovados em lotes**. Na primeira execução, seis casos terminaram sem falhas antes de o Android do emulador parar de responder. Após reiniciá-lo, o teste de modo noturno passou isoladamente e os dez casos restantes passaram juntos. A preparação dos testes mantém a tela acesa somente durante cada teste. O termômetro virtual foi estimulado durante a coleta e restaurado ao valor anterior. O último relatório instrumentado contém o lote final de dez casos. Não foi realizado POST de produção nem validação de quedas em aparelho físico.

## Verificação histórica — 06/10/2026

## Escopo e resultados

Na versão de 06/10, os sensores usados eram acelerômetro para detecção de queda, localização/velocidade, temperatura ambiente e pressão atmosférica. A bateria era obtida do Android. Giroscópio, proximidade e luminosidade foram integrados em 10/10, conforme a seção acima.

Ambiente: emulador `Medium_Phone`, Android 17/API 37, x86_64, página de 16 KiB; compilação com JDK 21 e SDK 36.1.

Resultado final: **19 testes aprovados** (5 unitários e 14 instrumentados), nenhum ignorado. APK de debug compilado. Lint concluído com **0 erros e 30 avisos**; os avisos incluem versões de SDK/dependências, strings na interface, convenções de compatibilidade e alocações em desenho.

| Verificação | Evidência |
|---|---|
| Acelerômetro | Callback do serviço com magnitude entre 0,9 e 1,1 g em repouso; testes de impacto, imobilidade, movimento, queda livre e cooldown |
| Localização e velocidade | GPS virtual em -23,55 / -46,63 com 10 nós; JSON com aproximadamente 18,52 km/h |
| Temperatura ambiente | Callback do termômetro virtual com 24,5 °C e JSON `temperatura: 24.5` |
| Pressão atmosférica | Callback do barômetro virtual com 1008,25 hPa e JSON `pressao: 1008.25` |
| Tela | Os quatro indicadores de sensores são encontrados e ficam visíveis ao rolar o painel |
| API | Os três campos estão no JSON serializado de rotina e queda, entregue ao transporte simulado; transporte HTTP testado separadamente com servidor local |
| Leituras inválidas | NaN, infinito, temperatura abaixo do zero absoluto, pressão não positiva e velocidade negativa não são enviados |
| Localização indisponível | Coordenadas/velocidade ausentes, vencidas, futuras ou sem permissão são omitidas; proteção pausada também omite sensores |
| GPS e rede | Uma atualização da rede sem velocidade preserva a leitura recente do GPS; velocidade zero é enviada como zero |
| Encerramento | Parar o serviço limpa todas as leituras em memória |

## Reproduzir no emulador

Use um emulador de teste. A suíte encerra o monitoramento e preserva/restaura preferências dentro de cada teste. O modo de verificação controlada concede localização ao app de teste. Os comandos abaixo alteram os sensores e a posição virtuais; anote os valores anteriores se precisar restaurá-los.

No primeiro terminal PowerShell, durante a execução dos testes:

```powershell
$adb = "$env:LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
& $adb -s emulator-5554 emu sensor set pressure 1008.25
for ($i = 0; $i -lt 60; $i++) {
    & $adb -s emulator-5554 emu sensor set temperature 23.5
    Start-Sleep -Milliseconds 1500
    & $adb -s emulator-5554 emu sensor set temperature 24.5
    & $adb -s emulator-5554 emu geo fix -46.63 -23.55 760 8 10
    Start-Sleep -Milliseconds 1500
}
```

No segundo terminal, na raiz do projeto:

```powershell
$env:JAVA_HOME = 'C:/Program Files/Android/Android Studio/jbr'
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew.bat :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.emulatorSensorCheck=true'
```

A alternância da temperatura é necessária neste emulador: inicialmente, `dumpsys sensorservice` mostrou aproximadamente `-1e30` em vez do valor configurado. Alterar a temperatura enquanto o sensor estava ativo produziu os callbacks corretos. O app descarta o valor inválido, sem enviá-lo à API. Apenas configurar o valor antes da coleta não bastou neste ambiente.

Relatórios gerados: `app/build/reports/tests/testDebugUnitTest/index.html`, `app/build/reports/androidTests/connected/debug/index.html` e `app/build/reports/lint-results-debug.html`.

## Limites

Os testes usam sensores virtuais e transporte simulado/servidor local. Não houve POST no servidor de produção e não foi validado um aparelho físico. O envio real deve ser conferido pelo ID de confirmação e pela última requisição/resposta no aplicativo. Sem termômetro ambiente ou barômetro, o envio pode usar uma estimativa recente do Open-Meteo, conforme a atualização de 19/10. Sem fonte válida, o campo é omitido. A temperatura da bateria nunca é utilizada.

Referências de unidades: [Location — Android](https://developer.android.com/reference/android/location/Location), [sensores ambientais — Android](https://developer.android.com/develop/sensors-and-location/sensors/sensors_environment). O [código do sensor virtual Goldfish](https://android.googlesource.com/device/generic/goldfish/+/b797129b%5E%21/) também documenta a emissão do valor sentinela na ativação do termômetro.
