# Apresentação — SensoriAll + API Socorro

## Preparação

1. Execute o app em celular/emulador com internet.
2. Em Ajustes → API Socorro → Editar identificação, informe seu nome/identificação acadêmica.
3. Escolha 15 segundos para demonstrar o alarme.
4. Ative a proteção e conceda localização e notificações para mostrar sensores. Aguarde GPS recente. No emulador, configure uma coordenada nos controles e explique que os sensores são simulados.

## Roteiro de 3–5 minutos

1. Apresente o problema: acidentes que impossibilitam pedir ajuda. Explique que esta versão detecta possíveis quedas e registra eventos na API acadêmica; o contrato não confirma resgate.
2. Mostre as três abas, os ajustes de sensibilidade e o histórico em Ajustes.
3. Toque “Testar alerta local”. Cancele em “Estou bem” ou deixe encerrar. Mostre o histórico; essa simulação não publica queda.
4. Toque “Enviar leitura agora” e confirme. Aguarde o ID. Em “Ver última requisição e resposta”, mostre `tipo_registro: 1`, HTTP 200 e `status: sucesso`.
5. Toque “Demonstrar queda na API” e confirme. Isso cria um registro real no servidor: tipo 2, usuário `[DEMO] ...`, sem intensidade fictícia. Mostre o ID e “Só quedas”. Identifique seu registro pelo ID, pois outros alunos podem enviar simultaneamente.
6. Explique o automático: depois do consentimento, envia rotina a cada 60 segundos durante a proteção e queda após detecção + contagem sem cancelamento. Primeira leitura cerca de 10 segundos após iniciar a sessão. Se ativar para demonstrar, desative/pause ao terminar.

## Explicação técnica

- POST `/socorro/` recebe JSON. GET retorna HTML, aberto no navegador; não é listagem JSON.
- Velocidade Android em m/s é multiplicada por 3,6 para km/h.
- `nivel_queda` usa o pico medido no impacto, não a aceleração de repouso no fim da contagem.
- As medições físicas de temperatura e pressão têm prioridade. Se faltarem, o app pode usar estimativas recentes do Open-Meteo. Campos sem fonte válida são omitidos.
- Giroscópio complementa a análise de impacto/repouso; proximidade sugere aparelho coberto; barômetro estima variação recente de altitude. Sem sensores opcionais, permanece a detecção pelo acelerômetro.
- Luminosidade reduz o brilho da janela do app no escuro durante a proteção. Alertas restauram o brilho normal. Esses novos sinais são locais e não acrescentam campos ao contrato da API.
- UUID identifica a instalação, sem telefone/IMEI. SMS e cadastro de contatos foram removidos.
- Cancelar alarme impede o envio daquela queda. Demonstração na API é uma ação explícita separada.
- Timeout pode ocorrer após a gravação; o app mostra “Envio não confirmado” e não repete POST automaticamente para evitar duplicatas.
- Sensores/contagem rodam em serviço em primeiro plano; HTTP em executor separado da interface. Encerramento do processo pode interromper envio.

## Se a rede falhar

Mostre status, detalhes da requisição/resposta e histórico. Confira o painel antes de repetir. A simulação local funciona offline. HTML no POST, HTTP diferente de 200 ou JSON sem confirmação/ID válido não contam como sucesso.

Testes automatizados usam servidor local e respostas simuladas. A disponibilidade/comportamento real do servidor precisa ser confirmado no ensaio autorizado da apresentação. Não provoque quedas físicas.
