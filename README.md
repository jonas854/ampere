# Ampere

**Monitor de bateria e medidor de carregamento para Android** — corrente em mA,
potência em W, tensão, temperatura, saúde da bateria, uso por app e histórico
dia a dia e hora a hora, num app só.

Sem root, sem anúncios, sem rastreadores e **sem permissão de internet**: tudo o
que o Ampere lê fica no aparelho.

## Recursos

- **Medidor ao vivo** — corrente de carregamento, potência, tensão e temperatura,
  atualizados a cada segundo enquanto carrega, com anel animado e notificação contínua.
- **Teste de velocidade do carregador** — lento, normal, rápido ou ultrarrápido,
  com detecção do protocolo negociado (USB PD/PPS, Quick Charge etc.) quando o
  kernel expõe essa informação.
- **Porcentagem com decimais** — ex.: `78,4%` em vez de `78%`, a partir do contador
  de carga ou de estimativa ancorada nas mudanças de porcentagem inteira.
- **Histórico por dia e por hora** — quanto cada dia usou/carregou de bateria,
  toque num dia para ver as horas, toque numa hora para ver os apps em tela.
  Inclui ~2 semanas de histórico que o Android já guardava antes da instalação
  (com as permissões opcionais abaixo).
- **Uso por app** — estimativa em mAh do próprio Android (tela ligada/desligada),
  ou tempo de tela como alternativa honesta quando não há acesso completo.
- **Saúde e capacidade** — capacidade atual vs. de projeto, ciclos de carga e
  condições que o aparelho expõe.
- **Impulso de carregamento** — mede a corrente, para os apps escolhidos em
  segundo plano e mede de novo, mostrando o ganho real (inclusive quando é zero).
- **Congelar apps** — parada forçada via Acessibilidade ou, opcionalmente, via
  Shizuku (pausar/desativar).
- **Alertas** — carga completa, limite de carga personalizado (ex.: 80%),
  superaquecimento e bateria fraca.
- **Widget e tile de Configurações rápidas** — nível e corrente num relance.
- **Interface Material 3** em português, com temas claro/escuro.

## O que ele não promete

- App nenhum aumenta a corrente que o carregador entrega — isso é negociado entre
  o carregador e o chip de carga. O Impulso apenas reduz o que o próprio celular
  consome, e mede antes/depois.
- O limite de carga é um **alarme**, não um corte: parar o carregamento aos 80%
  exige root (ou o recurso do próprio sistema).
- Alguns aparelhos (ex.: Samsung e Xiaomi recentes) negam acesso a
  `/sys/class/power_supply` até para o shell. Nesses casos, tensão do carregador,
  protocolo PD/QC, ciclos e capacidade de projeto aparecem como `—` — nunca um
  número inventado. **Configurações → Fontes de dados do aparelho** lista o que
  o seu celular permite ler.

## Permissões opcionais via USB

Tudo funciona sem nenhuma concessão manual. Para histórico antigo do Android,
uso por app em mAh e Economia de bateria pelo Impulso, conceda uma vez — **sem
computador, se você já usa o Shizuku**: em Configurações → Permissões e acesso →
**Conceder permissões via Shizuku** (o Ampere usa a identidade shell do Shizuku
para rodar `pm grant` em si mesmo; o Shizuku precisa estar ativo e o Ampere
autorizado nele). Ou, com o celular conectado e a depuração USB ativa, rode:

```bash
adb shell pm grant com.ampere.app android.permission.DUMP
adb shell pm grant com.ampere.app android.permission.PACKAGE_USAGE_STATS
adb shell pm grant com.ampere.app android.permission.WRITE_SECURE_SETTINGS
```

Para parada forçada sem Shizuku, ative o **Ampere** em Configurações →
Acessibilidade (se o Android marcar como “configuração restrita”, abra
Informações do app → ⋮ → **Permitir configurações restritas** antes).

Shizuku (opcional) destrava apenas **Pausar**, **Desativar** e restringir apps
de sistema — o restante funciona sem ele.

## Compilando

| Componente | Versão |
|---|---|
| Android Gradle Plugin | 9.4.0 (Kotlin embutido 2.2.10) |
| Gradle | 9.7.1 |
| JDK | 17+ |
| compileSdk / targetSdk | 37 (Android 17) |
| minSdk | 26 (Android 8.0) |

```bash
./gradlew :app:assembleDebug   # APK de debug
./gradlew :app:installDebug    # instala num aparelho conectado via adb
./gradlew :app:ampereApk       # copia o APK para dist/Ampere.apk
```

> O primeiro build é lento (o Gradle compila os scripts Kotlin DSL); os
> seguintes usam cache.

## Arquitetura

Módulo único, DI manual enxuta (`core/AppGraph.kt`):

```
core/
  battery/     telemetria (framework + sysfs), calibração de sinal/unidade da corrente
  privileged/  níveis de acesso: local (DUMP via USB), Shizuku, Acessibilidade
  boost/       medir → agir → medir de novo
  alerts/      alertas com trava (edge-triggered)
  data/        DataStore, Room (histórico/sessões), repositórios de uso
feature/       dashboard · histórico · impulso · congelar · configurações
service/       serviço em primeiro plano, widget Glance, tile QS, receivers
```

## Privacidade

O Ampere **não tem permissão de internet**. Nenhuma leitura, nome de app ou
histórico sai do aparelho. O serviço de monitoramento só roda enquanto carrega
(desligável nas configurações) e a amostragem com a tela desligada cai para 30 s.

## Origem

O Ampere foi desenvolvido a partir do projeto open-source
[VoltCore](https://github.com/ABDURREHMAN629/voltcore), com identidade própria,
correções de calibração para aparelhos Samsung e evolução contínua daqui para frente.
