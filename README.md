# Raky Remote

Painel web para controlar **um dispositivo Android próprio**, com autorização explícita no aparelho.

## Estado atual

Esta primeira entrega é somente a interface web (protótipo). Os botões ficam desabilitados até existir um servidor WSS e um app Android pareado. **Ainda não transmite vídeo nem controla o aparelho.**

## Objetivo

- Visualização da tela Android em tempo real.
- Captura de tela sob comando.
- Rolagem e navegação autorizadas.
- Automação de toques com iniciar/parar e parâmetros.
- Acesso por computador ou outro celular.

## Arquitetura planejada

1. **Android (Kotlin):** MediaProjection para captura de tela, com consentimento do sistema; AccessibilityService para gestos/toques permitidos pelo Android.
2. **Sinalização e comandos:** servidor WebSocket seguro (WSS), autenticação por token de pareamento temporário e autorização por dispositivo.
3. **Vídeo:** WebRTC para transmitir a tela com baixa latência.
4. **Web:** este painel, acessível em navegadores modernos.

## Segurança

- Pareamento iniciado e confirmado no próprio Android.
- Token temporário, revogável e nunca embutido no código público.
- HTTPS/WSS; nunca expor um servidor sem autenticação.
- Indicador visível de captura/controle e botão de desconexão no Android.
- Não usar para monitorar ou controlar aparelhos sem consentimento.
- Jogos e aplicativos podem bloquear automação; respeite regras e proteções de cada serviço.

## Hospedagem

O painel estático pode ser publicado gratuitamente no GitHub Pages. A transmissão e o controle exigem um serviço de sinalização/relay; planos gratuitos têm limites e podem mudar. O GitHub Pages sozinho não executa o servidor nem o app Android.

## Próximas etapas

- Criar o projeto Android nativo.
- Implementar pareamento seguro e canal de comandos.
- Implementar captura com MediaProjection e WebRTC.
- Testar primeiro em aparelho próprio, com confirmação visível de permissões.
