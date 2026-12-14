# SensoriAll

<img src="app/src/main/res/drawable-nodpi/sensoriall_logo.png" alt="Logotipo do SensoriAll" width="96">

O SensoriAll é um aplicativo Android acadêmico que usa os sensores do aparelho para identificar indícios de queda, disparar um alerta local e, com consentimento, registrar eventos na API Socorro. Ele também permite explorar leituras em tempo real e consultar a previsão do tempo.

**A detecção é experimental. A API Socorro registra ocorrências e não aciona serviços de emergência.**

## Capturas

| Proteção | Monitoramento ativo | Ajustes de proteção | Gráficos de sensores |
| --- | --- | --- | --- |
| <img src="docs/screenshots/protecao.webp" alt="Tela inicial da aba Proteção" width="180"> | <img src="docs/screenshots/monitoramento-ativo.webp" alt="Painel Proteção com monitoramento ativo" width="180"> | <img src="docs/screenshots/ajustes-de-protecao.webp" alt="Tela de ajustes com controles da API Socorro" width="180"> | <img src="docs/screenshots/graficos-de-sensores.webp" alt="Gráficos de leituras dos sensores do aparelho" width="180"> |

## Como funciona

| Aba | O que você encontra |
| --- | --- |
| **Proteção** | Monitoramento em primeiro plano e simulação de alerta local. Um impacto seguido de repouso pode disparar alarme sonoro, vibração e notificação, com 15, 30 ou 60 segundos para cancelar. Giroscópio, proximidade e barômetro complementam a detecção quando disponíveis. |
| **Ajustes** | Sensibilidade, histórico, permissões e controles da API Socorro. |
| **Sensores** | Gráficos dos últimos 30 segundos, de acordo com o hardware disponível. O microfone é opcional e exibe o nível do áudio ambiente. A previsão do tempo usa localização autorizada e dados da Open-Meteo. |

## Executar

1. Clone este repositório e abra a pasta no Android Studio.
2. Instale a plataforma Android SDK 36.1 no SDK Manager e sincronize o Gradle. O projeto usa Kotlin com o suporte integrado do Android Gradle Plugin 9.2.1, Gradle 9.4.1 e JDK 21 para o daemon.
3. Execute a configuração `app` em um aparelho ou emulador com Android 8.1 (API 27) ou superior. A disponibilidade das leituras depende dos sensores do dispositivo.
4. Em **Proteção**, use **Testar alerta local** para experimentar o alarme sem criar um registro de queda na API.

## API e privacidade

- O envio automático vem desativado. Quando autorizado e com a proteção ativa, o app envia leituras de rotina e registra alertas de queda cuja contagem termina sem cancelamento. Cada envio manual exige confirmação.
- Conforme a disponibilidade e as permissões, um registro pode incluir identificação informada pelo usuário, UUID da instalação, modelo, bateria, localização, velocidade e leituras de sensores. A API confirma a gravação com um ID.
- O microfone processa as amostras em memória, sem gravar nem transmitir áudio. A consulta de clima envia coordenadas arredondadas à Open-Meteo. O histórico de eventos fica no armazenamento privado do app.

## Testes

No Windows, a partir da raiz do projeto:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
.\gradlew.bat :app:connectedDebugAndroidTest
```

No macOS ou Linux, use `./gradlew` com as mesmas tarefas. Execute a suíte instrumentada em um emulador de teste, pois ela encerra o monitoramento. Os testes usam transporte simulado ou servidor local para a API Socorro. O APK de depuração é gerado em `app/build/outputs/apk/debug/app-debug.apk`.

## Documentação

- [Detalhes técnicos e contrato da API Socorro](docs/DETALHES-TECNICOS.md)
- [Roteiro de apresentação](docs/APRESENTACAO.md)
- [Histórico de validação e roteiro de testes dos sensores](docs/TESTES-SENSORES.md)
