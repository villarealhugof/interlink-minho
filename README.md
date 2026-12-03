# InterLink Minho · Protótipo M3

Sistema de apoio à decisão para a análise de ligações intermunicipais de transporte público. O primeiro incremento implementa a Pipeline B sobre oferta GTFS previamente preparada. O caso das paragens 186 → 16 verifica o comportamento dos filtros com dados do exemplo TUB. A cobertura do corredor intermunicipal requer validação própria.

## Começar

1. Ler a [distribuição das tarefas](docs/plano.md) e a ficha do respetivo componente no [documento M3](docs/referencias/InterLink_Minho_M3_Desafios_1_a_5.docx).
2. Com Python 3.8 ou superior, executar na raiz os comandos abaixo (em Windows pode usar-se `py -3` em vez de `python3`).
3. Cada pessoa começa pelo exemplo de entrada da sua etapa. O produtor e o consumidor de cada tópico comparam os campos antes de juntar as rotas.

```sh
python3 scripts/verificar_exemplo.py
python3 scripts/preparar_pedido.py
```

O primeiro comando verifica os exemplos extraídos dos anexos. O segundo escreve em stdout um pedido novo com IDs únicos e 60 segundos de validade. A data de serviço mantém-se para selecionar a mesma oferta histórica. Quando o produtor estiver implementado, deve gerar o pedido no momento do envio.

## Conteúdo

| Diretório | Utilização |
|---|---|
| docs/referencias | Relatório M2 para decisões e RNF, Excel 4SRS para responsabilidades, Word M3 para contratos e testes. |
| docs | Plano de trabalho, fluxo Git e guião de integração. |
| exemplos/186-16 | Cinco mensagens de referência. MSG02 a MSG05 servem de saídas esperadas e de entradas para desenvolver cada etapa isoladamente. |
| dados | Proveniência e preparação da oferta e dos critérios. |
| scripts | Verificação dos exemplos e geração local de pedidos. |
| src | Espaço para a implementação Camel. A aplicação, o broker e a persistência são tarefas do primeiro incremento. |

## Colocar no GitHub

O ZIP contém o repositório Git inicializado, com um primeiro commit em `main`. Extrair a pasta inteira. Um elemento cria um repositório **privado** vazio no espaço escolhido pelo grupo (os documentos académicos identificam os autores), sem gerar README ou licença. Dentro da pasta extraída, substituir URL_DO_REPOSITORIO pelo endereço fornecido pelo GitHub.

```sh
git status
git remote add origin URL_DO_REPOSITORIO
git push -u origin main
```

Adicionar os restantes quatro colegas em Settings → Collaborators ou pela equipa da organização. Cada colega aceita o convite e usa `git clone URL_DO_REPOSITORIO`. Para começar uma tarefa, atualizar main com `git pull --ff-only` e criar uma branch, por exemplo `git switch -c feat/b2-pesquisa`. Abrir um pull request para main, indicar a mensagem usada como entrada, o resultado observado e pedir revisão ao colega indicado no plano.

Os slides da UC ficam na plataforma da disciplina. Se o grupo disponibilizar o projeto editável Visual Paradigm, colocá-lo em docs/referencias com a versão correspondente ao M2.
