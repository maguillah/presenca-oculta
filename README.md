# Presença Oculta

Experiência imersiva de **áudio espacial 3D** em tempo real para viver de **fone de ouvido e tela preta**.
Não é um jogo: não há pontos, placar, vitória ou derrota. É estar dentro de um lugar escuro onde existe uma presença invisível que reage ao que você faz, ao seu silêncio, à sua voz e ao cômodo onde você está.

## Gratuidade e privacidade

- **100% gratuito**: sem assinatura, sem anúncios, sem compras no aplicativo e sem cartão de crédito.
- **Modo Solo sem login**: entra direto, sem conta, sem sala e sem esperar ninguém.
- **Modo em Grupo no plano gratuito (Firebase Spark)**: sincroniza sala com código, início simultâneo, eventos da presença e posição estimada entre os aparelhos.
- **Privacidade absoluta da voz**: o áudio do microfone **nunca** é gravado nem enviado para servidor algum. No modo em grupo, a voz trafega diretamente entre os celulares conectados na **mesma rede Wi-Fi local** (UDP P2P comprimido em G.711 μ-law na porta `47392`).

---

## Principais recursos implementados

- **Sem cenário fixo — imersão feita do ambiente real**: não existe casa abandonada, caverna ou cenário pré-definido. O aplicativo escuta o lugar onde você está agora (quarto, sala, quintal, rua, trabalho, qualquer lugar) pelo microfone, analisa sua acústica em tempo real (ruído de fundo, abertura e brilho) e transforma os barulhos reais do ambiente em reflexões misteriosas posicionadas em 3D.
- **Transição viva entre ambientes**: ao sair de um lugar para outro (ex.: quarto → sala → quintal → rua), o ambiente anterior fica para trás, longe e abafado, enquanto o novo passa a ser a base da imersão.
- **Fone de ouvido obrigatório**: sem fone conectado (cabo, USB ou Bluetooth), a experiência não inicia.
- **Tela preta pura (`#000000`)**: sem menus, imagens ou indicadores visuais durante a imersão — apenas um botão discreto de lanterna na parte inferior.
- **Áudio espacial 3D em tempo real**:
  - Panning binaural com **ITD** (diferença de tempo entre os ouvidos), **ILD** (intensidade) e filtro de escurecimento traseiro (sons atrás soam realmente atrás).
  - **Rastreamento de cabeça**: usando o giroscópio / sensor de rotação do aparelho (com remapeamento via `DisplayManager`), virar o celular gira o som ao redor da cabeça.
  - **Distância e oclusão de parede**: perto é claro e seco; longe ganha eco compatível com o espaço real; em outro ambiente fica abafado como atrás de uma parede.
  - **Tremor grave no fone**: sub-grave de baixa frequência (35–46 Hz) sincronizado com batimento cardíaco e aproximação da presença. **Sem vibração forte do motor do celular.**
  - **Limite de volume seguro**: limitador suave (`tanh`) com teto de segurança para nenhum susto machucar o ouvido.
- **Retorno real da voz com eco adaptado ao local**: microfone com baixa latência, reverberação e timbre que acompanham o ambiente real onde a pessoa está naquele momento.
  - Falar alto congela brevemente os sons e atrai a presença rápido.
  - Sussurrar faz ela se aproximar devagar.
  - Ficar em silêncio e parado faz ela perder o rastro.
- **Lanterna real falhando**: usa `CameraManager.setTorchMode` (sem pedir permissão desnecessária de câmera), simulando bateria morrendo com clique e zumbido elétrico sincronizados no fone. Quando a presença chega perto, a lanterna falha mais. Acender afasta por um momento, mas revela sua posição.
- **Presença com comportamento e memória**: alterna entre rondar, ouvir, perseguir, aproximar e recuar; prioriza quem está sozinho no grupo; lembra localmente (`DataStore`) os ambientes onde você costuma se esconder entre sessões.
- **Horário real**: de madrugada (`23:00–05:00`) a experiência fica naturalmente mais pesada.
- **Começo guiado, fim suave e emergência**:
  - Teste de fone, teste real de voz com eco, teste espacial 3D (Esquerda / Atrás / Direita), escolha de intensidade (`Leve`, `Médio`, `Pesado`), aviso de bateria baixa e calibração de cômodos.
  - Botão **Voltar**: **Fim suave** (afasta os sons lentamente por ~4,6s sem corte brusco).
  - **Segurar qualquer ponto da tela por 3 segundos**: **Emergência imediata** (corta o áudio na hora, apaga a lanterna, restaura o brilho e volta para a tela inicial).

---

## Como baixar pelo GitHub e compilar no Termux (grátis)

### 1. Preparar o Termux

Instale o **Termux** (recomendado via F-Droid) e rode:

```bash
pkg update && pkg upgrade -y
pkg install git openjdk-17 wget unzip -y
```

### 2. Baixar o projeto do GitHub

```bash
git clone https://github.com/SEU-USUARIO/presenca-oculta.git
cd presenca-oculta
```

### 3. Instalar o Android SDK Command-Line Tools no Termux

```bash
mkdir -p $HOME/android-sdk/cmdline-tools
cd $HOME/android-sdk/cmdline-tools
wget https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip commandlinetools-linux-*.zip
mv cmdline-tools latest
rm commandlinetools-linux-*.zip

export ANDROID_HOME=$HOME/android-sdk
export PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools

yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"
```

### 4. Compilar o APK Debug

Na pasta do projeto:

```bash
cd ~/presenca-oculta
export ANDROID_HOME=$HOME/android-sdk
export ANDROID_SDK_ROOT=$HOME/android-sdk
chmod +x gradlew
./gradlew :app:assembleDebug
```

O APK será gerado em:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Para copiar para a pasta Downloads do celular (se concedido acesso ao armazenamento com `termux-setup-storage`):

```bash
cp app/build/outputs/apk/debug/app-debug.apk ~/storage/downloads/PresencaOculta.apk
```

---

## Como configurar o Firebase gratuito (plano Spark)

O projeto já vem configurado para compilar com o Firebase provisionado automaticamente no AI Studio. Se você clonar o repositório para usar em um projeto **próprio e 100% gratuito**:

1. Acesse o [Console do Firebase](https://console.firebase.google.com/) e crie um projeto no plano **Spark (gratuito)**.
2. Ative **Cloud Firestore** (modo produção).
3. Ative **Authentication → Google** (necessário para proteger as salas contra invasões; o Modo Solo **não** pede login).
4. Registre o app Android com o pacote `com.aistudio.presencaoculta.vrkmzx` e o **SHA-1 / SHA-256** da sua chave de assinatura debug.
5. Baixe o arquivo `google-services.json` e substitua em `app/google-services.json`.
6. Em `app/src/main/res/values/firebase_applet_config.xml`, informe o ID do seu banco Firestore (se usar o banco padrão no seu projeto pessoal, use `(default)`).
7. Publique o arquivo `firestore.rules` incluído na raiz do projeto.

> Dica: Se você quiser rodar apenas o **Modo Solo**, nem precisa configurar Firebase nenhum — o aplicativo funciona totalmente offline.

---

## Como calibrar os ambientes

1. Antes de entrar, abra **Preparação** (Modo Solo) ou crie a sala (Modo em Grupo).
2. Edite a lista de cômodos (até 8 ambientes, ex.: `Quarto`, `Sala`, `Corredor`, `Cozinha`, `Banheiro`, `Varanda`).
3. Escolha o cômodo inicial e toque em **Apagar a tela e entrar**.
4. Conforme você caminha com o celular (usando detector de passos + direção), o aplicativo atualiza o cômodo estimado automaticamente e altera a reverberação e o abafamento de parede.

---

## Como testar Solo e em Grupo

### Teste Solo
1. Conecte um fone de ouvido com fio, USB ou Bluetooth.
2. Na tela inicial, escolha a intensidade (`Leve`, `Médio` ou `Pesado`).
3. Toque em **Entrar no modo solo**.
4. Faça o teste de eco no microfone e o teste espacial 3D (Esquerda / Atrás / Direita) virando o celular.
5. Toque em **Apagar a tela e entrar**. Experimente ficar em silêncio, sussurrar, falar alto e ligar a lanterna discreta.

### Teste em Grupo (mesmo local)
1. Conecte **todos os celulares na mesma rede Wi-Fi** (para a voz P2P direta funcionar em baixa latência).
2. Em todos os aparelhos, conecte fones de ouvido.
3. No primeiro celular, toque em **Modo em grupo**, crie a sala e compartilhe o **código de 6 letras/números**.
4. Nos demais celulares, entre usando o mesmo código.
5. O anfitrião calibra os cômodos e toca em **Iniciar todos juntos** — todos entram na tela preta ao mesmo tempo.
6. Caminhem para cômodos diferentes: quem está junto ouve o mesmo evento sincronizado; quem se afasta ouve voz e eventos mais baixos e abafados como atrás da parede. Se a internet cair no meio, cada celular continua rodando localmente e ressincroniza quando voltar.

---

## Aviso de saúde e segurança

- Use sempre em volume moderado. O aplicativo inclui limitador automático de segurança.
- Tome cuidado ao caminhar no escuro: evite escadas, móveis pontiagudos e objetos no chão.
- Se sentir desconforto, pressione **Voltar** para sair suavemente ou **segure qualquer ponto da tela por 3 segundos** para parar tudo imediatamente.
