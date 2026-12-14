# Detalhes técnicos do SensoriAll

[Voltar ao README](../README.md)

## Instalação e identidade visual

O identificador Android é `com.example.sensoriall`. O APK instala como um aplicativo separado da versão com o identificador anterior. A nova instalação gera seu próprio UUID e começa com configurações e histórico vazios.

O [logotipo](../app/src/main/res/drawable-nodpi/sensoriall_logo.png) aparece no cabeçalho, no painel de proteção, na navegação, no ícone do aplicativo, na abertura do Android 12+ e na notificação. A [variante com transparência](../app/src/main/res/drawable-nodpi/ic_sensoriall_notification.png) é usada no ícone pequeno da notificação e nos ícones temáticos.

## Fluxos

- Acelerômetro identifica impacto seguido de imobilidade; a sensibilidade ajusta a heurística experimental, com limite de impacto de 3,4 g (baixa), 3,0 g (padrão) ou 2,6 g (alta). Giroscópio, proximidade e variação barométrica complementam a análise quando disponíveis.
- Luminosidade ativa modo noturno até 10 lux e restaura o brilho normal a partir de 20 lux. O ajuste vale apenas para a janela do app durante a proteção; alertas, pausa e saída da tela restauram a política de brilho do Android.
- Alarme sonoro, vibração e notificação dão 15, 30 ou 60 segundos para cancelar.
- Sem resposta, registra o evento localmente e, com envio automático habilitado, faz `POST https://ideaberta.com.br/socorro/` com `tipo_registro: 2`.
- Com proteção e envio ativos, tenta uma leitura normal (tipo 1) após 10 segundos de sessão e a cada 60 segundos. Pula leituras durante alertas ou outro envio. A queda pode aguardar um envio já iniciado.
- Simulação local nunca envia uma queda. Demonstração da API é separada, exige confirmação, envia tipo 2 com usuário `[DEMO] ...` e sem impacto fictício.
- Envios manuais são únicos e não habilitam transmissão periódica.
- Painel HTML abre no navegador com `pagina=1&filtro=0` (todos) ou `filtro=2` (quedas).

**A API registra eventos; o contrato não oferece acionamento ou confirmação de resgate.** Sucesso exige HTTP 200, JSON com `status: sucesso` e ID inteiro positivo. ID e horário retornados aparecem no status/histórico; requisição e resposta ficam disponíveis em Ajustes.

## Campos do contrato

| Campo | Origem e unidade |
|---|---|
| usuario | Nome/identificação do aluno, até 150 caracteres; prefixo [DEMO] na demonstração |
| tipo_registro | 1 = rotina; 2 = queda/alerta sem resposta ou demonstração explícita |
| device_id | UUID persistente da instalação; muda ao apagar dados/reinstalar |
| modelo | Fabricante e modelo Android, até 100 caracteres |
| bateria | Carga real, 0–100% |
| latitude / longitude | Localização com permissão, proteção ativa e idade máxima de 5 minutos |
| velocidade | Última localização válida com velocidade, até 5 minutos, m/s convertidos para km/h; uma atualização de rede sem velocidade não apaga a leitura do GPS |
| temperatura | Sensor ambiente, °C; sem leitura local, estimativa recente do Open-Meteo |
| pressao | Barômetro, hPa; sem leitura local, pressão de superfície do Open-Meteo |
| nivel_queda | Pico em g do candidato confirmado pelo detector; omitido em rotina/alertas manuais/demonstrações |

Todos os campos são opcionais no contrato. O app pede identificação para a apresentação. Não fabrica coordenadas nem valores de sensores ausentes.

O painel **Sensores locais** mostra acelerômetro, localização, velocidade, temperatura ambiente e pressão atmosférica. A coleta de localização solicita atualizações a cada 5 segundos, sem distância mínima, para também receber a velocidade zero ao parar. Permissão de localização é necessária para transmitir coordenadas e velocidade. Leituras inválidas são descartadas e os dados em memória são limpos ao pausar/reiniciar a sessão. O painel local usa sensores físicos. Para o envio à API, temperatura e pressão ausentes são completadas por estimativas do Open-Meteo; a temperatura da bateria nunca é utilizada. A velocidade continua dependendo de uma leitura válida do GPS, incluindo zero quando informado pelo Android.

Em **Permissões do aparelho**, velocidade (km/h) solicita localização precisa; temperatura ambiente (°C) e pressão atmosférica (hPa) mostram a disponibilidade dos sensores e dispensam permissão individual do Android. O botão de localização solicita o acesso sem ativar o monitoramento. Após mudar essa permissão durante uma sessão, pause e ative a proteção novamente para iniciar a coleta com o novo acesso.

O painel e a área de permissões também mostram giroscópio (rad/s), proximidade e luminosidade (lux). Não exigem novas permissões de execução. A proximidade apenas sugere um objeto cobrindo o sensor, sem identificar com certeza bolso/mochila. O barômetro mantém o envio de `pressao` em hPa e também fornece uma estimativa local de variação de altitude em uma janela de até 3 segundos. Giroscópio, proximidade, luminosidade e variação de altitude são usados localmente; nenhum campo fora do contrato foi acrescentado à API.

A detecção mantém o impacto, a queda livre, o prazo máximo de 7 segundos e o cooldown anteriores. Com giroscópio recente, repouso exige também rotação abaixo de 0,8 rad/s. Com proximidade indicando sensor coberto no impacto ou até 1 segundo depois, uma batida isolada é descartada mesmo que seguida de repouso. O alerta exige um indício adicional (queda livre nos 900 ms anteriores ao impacto, rotação de pelo menos 2 rad/s próxima ao impacto ou descida barométrica estimada de pelo menos 0,8 m) e 3 segundos contínuos de repouso. Descobrir o sensor não libera o candidato já marcado como coberto. Sem indicação de proximidade, a regra de 2 segundos é mantida. Esses limites são heurísticos experimentais: o filtro pode deixar de identificar quedas sem indícios adicionais, e sua precisão precisa de validação física. Rotação e variação de altitude vencem após 1 segundo. Proximidade/luz mantêm o último estado da sessão porque emitem eventos quando o valor muda. Todas as leituras e o histórico curto de altitude são limpos ao parar.

## Rede e dados

A aba **Sensores** oferece gráficos dos últimos 30 segundos de acelerômetro, giroscópio, campo magnético, luminosidade e proximidade, conforme o hardware disponível. A interface atualiza a cada 250 ms; sensores contínuos sem eventos por mais de 2 segundos aparecem sem leitura. Sensores de mudança de estado mantêm o último valor da sessão. Os gráficos usam escala automática e intensidade total para sensores de três eixos. A coleta desta tela é independente do serviço de proteção, funciona com a proteção pausada e termina ao sair da aba ou colocar o aplicativo em segundo plano. O histórico dos gráficos fica apenas em memória e reinicia ao retornar. Os cartões **Temperatura ambiente** e **Umidade relativa** repetem os valores da consulta Open-Meteo, com a mesma formatação do cartão de clima; ficam sem valor até a consulta retornar. A pressão atmosférica não é exibida nesta aba.

No cartão **Tempo na sua região**, toque em **Usar localização para ver clima**. A consulta aceita localização aproximada, usa uma posição com até 5 minutos ou aguarda até 20 segundos por uma nova posição. Coordenadas arredondadas a duas casas decimais são enviadas via HTTPS à [Open-Meteo](https://open-meteo.com/en/docs), sem identificação, ID de instalação ou leituras de sensores. São exibidos temperatura atual estimada, sensação térmica, umidade, vento e previsão de cinco dias (mínima, máxima e probabilidade de chuva), com data/hora no fuso da região. Atualizações são manuais; falhas de rede, localização desativada e permissão negada permitem tentar novamente. Durante a proteção, outra consulta ao Open-Meteo completa temperatura e pressão ausentes nos envios à API Socorro. Usa localização recente com permissão, coordenadas arredondadas, previsão recebida há no máximo 15 minutos e distância de até 10 km da região consultada. Tentativas são limitadas a uma por minuto e a rede não atrasa alertas de queda. Sensores físicos têm prioridade; sem uma fonte válida, o campo é omitido. A estimativa não alimenta o detector de quedas. Dados meteorológicos atribuídos à Open-Meteo sob CC BY 4.0; o endpoint público deve respeitar os limites e termos de uso não comercial do provedor.

HTTPS obrigatório, sem fallback HTTP, validação TLS padrão, JSON UTF-8 e rede fora da thread da interface. Timeouts de conexão/leitura de 10 segundos; resposta limitada a 16 KiB; POST não segue redirecionamentos. O contrato não define autenticação; nenhuma credencial foi inventada.

Envio automático vem desligado. A ativação informa os dados compartilhados e sua possível exibição no painel web. Desativar impede novos envios automáticos; requisições já iniciadas podem terminar. Cada envio manual exige confirmação. Dados recebidos ficam sob gestão do servidor; o contrato não tem exclusão.

Sem fila persistente nem reenvio automático: a API não define idempotência. Um timeout pode acontecer depois de o servidor salvar o registro. Consulte o painel antes de repetir. Não há garantia de entrega após encerramento do processo, nem de atendimento de emergência.

Configurações, UUID, última requisição/resposta (podem conter localização) e últimos 100 eventos ficam no armazenamento privado, com backup desativado. Localização ao vivo fica em memória. SMS e contatos continuam removidos; a migração preserva eventos antigos e remove dados obsoletos. Notificações Android locais permitem acompanhar o serviço e cancelar alarmes.

O cartão **Áudio ambiente** usa o mesmo gráfico de 30 segundos dos sensores. Toque em **Ativar microfone** e permita o acesso ao microfone; **Parar microfone** encerra a captura. O nível exibido é a amplitude RMS em percentual do limite digital, não decibéis calibrados. A captura pausa ao colocar o app em segundo plano e termina ao trocar de aba. As amostras são processadas apenas em memória, sem salvar arquivos ou enviar áudio. A implementação usa leituras não bloqueantes de [AudioRecord](https://developer.android.com/reference/android/media/AudioRecord). Os cartões de sensores não exibem nomes técnicos de fabricantes/modelos.

## Testes e limites

`FallDetectorTest`: impacto, imobilidade, cooldown, pico em g, movimento e queda livre. `SocorroTransportTest`: servidor HTTP local de teste, JSON UTF-8 com os três campos de sensores, erro HTTP e bloqueio de redirecionamento. `SafetyFlowTest`: navegação, ausência de SMS, migração, alarmes, contrato/unidades/omissões, respostas, consentimento, sucesso/falha assíncronos com transporte simulado e simulação sem envio. Também verifica coleta pelo serviço, limpeza ao parar, preservação da velocidade do GPS, velocidade zero, valores inválidos/expirados/futuros, permissão negada e os três campos serializados nos tipos 1 e 2. Os testes não fazem POST no servidor dos professores.

Para testar a coleta no emulador, configure pressão e GPS e altere a temperatura durante a execução: o sensor virtual pode emitir um valor inválido ao ser ativado e só fornecer uma leitura válida após mudança. O teste aguarda callbacks dos sensores presentes; valores ausentes ou inválidos não contam como uma leitura aprovada. O roteiro e os limites da verificação estão em [docs/TESTES-SENSORES.md](TESTES-SENSORES.md).

Use emulador de teste: a suíte instrumentada preserva/restaura preferências, mas encerra o monitoramento. Adianta a expiração do alarme somente em memória. As capturas do aplicativo estão no [README](../README.md#capturas).

Detecção experimental pode falhar/gerar falsos alertas e não substitui serviços de emergência. Não provoque quedas reais. Monitoramento consome bateria e pode parar por restrições do Android/fabricante, reinício ou parada forçada; nesses casos, abra o app e ative novamente.
