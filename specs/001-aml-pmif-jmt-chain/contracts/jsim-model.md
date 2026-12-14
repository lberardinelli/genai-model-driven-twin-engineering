# Contract: JMT model and results files

Shapes verified against JMT 1.5.0 on 2026-12-14 (research R-4…R-6): the M/M/1 model below
validates against `SIMmodeldefinition.xsd` and simulates headless. It becomes
`tests/fixtures/jmt/mm1.jsim`.

## Model written by `pmif2jsim` (`jmt-model.jsim`)

Verified single-class skeleton (one source, one FCFS queue, one sink):

```xml
<?xml version="1.0" encoding="UTF-8"?>
<sim xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
     xsi:noNamespaceSchemaLocation="SIMmodeldefinition.xsd"
     name="mm1" seed="42" maxSamples="1000000" disableStatisticStop="false">
  <userClass name="C1" type="open" priority="0" referenceSource="Source"/>
  <node name="Source">
    <section className="RandomSource">
      <parameter classPath="jmt.engine.NetStrategies.ServiceStrategy" name="ServiceStrategy" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="jmt.engine.NetStrategies.ServiceStrategies.ServiceTimeStrategy" name="ServiceTimeStrategy">
          <subParameter classPath="jmt.engine.random.Exponential" name="Exponential"/>
          <subParameter classPath="jmt.engine.random.ExponentialPar" name="distrPar">
            <subParameter classPath="java.lang.Double" name="lambda"><value>0.5</value></subParameter>
          </subParameter>
        </subParameter>
      </parameter>
    </section>
    <section className="ServiceTunnel"/>
    <section className="Router">
      <parameter classPath="jmt.engine.NetStrategies.RoutingStrategy" name="RoutingStrategy" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="jmt.engine.NetStrategies.RoutingStrategies.RandomStrategy" name="Random"/>
      </parameter>
    </section>
  </node>
  <node name="Q1">
    <section className="Queue">
      <parameter classPath="java.lang.Integer" name="size"><value>-1</value></parameter>
      <parameter classPath="java.lang.String" name="dropStrategies" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="java.lang.String" name="dropStrategy"><value>drop</value></subParameter>
      </parameter>
      <parameter classPath="jmt.engine.NetStrategies.QueueGetStrategies.FCFSstrategy" name="FCFSstrategy"/>
      <parameter classPath="jmt.engine.NetStrategies.QueuePutStrategy" name="QueuePutStrategy" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="jmt.engine.NetStrategies.QueuePutStrategies.TailStrategy" name="TailStrategy"/>
      </parameter>
    </section>
    <section className="Server">
      <parameter classPath="java.lang.Integer" name="maxJobs"><value>1</value></parameter>
      <parameter classPath="java.lang.Integer" name="numberOfVisits" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="java.lang.Integer" name="numberOfVisits"><value>1</value></subParameter>
      </parameter>
      <parameter classPath="jmt.engine.NetStrategies.ServiceStrategy" name="ServiceStrategy" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="jmt.engine.NetStrategies.ServiceStrategies.ServiceTimeStrategy" name="ServiceTimeStrategy">
          <subParameter classPath="jmt.engine.random.Exponential" name="Exponential"/>
          <subParameter classPath="jmt.engine.random.ExponentialPar" name="distrPar">
            <subParameter classPath="java.lang.Double" name="lambda"><value>1.0</value></subParameter>
          </subParameter>
        </subParameter>
      </parameter>
    </section>
    <section className="Router">
      <parameter classPath="jmt.engine.NetStrategies.RoutingStrategy" name="RoutingStrategy" array="true">
        <refClass>C1</refClass>
        <subParameter classPath="jmt.engine.NetStrategies.RoutingStrategies.EmpiricalStrategy" name="Probabilities">
          <subParameter classPath="jmt.engine.random.EmpiricalEntry" name="EmpiricalEntryArray" array="true">
            <subParameter classPath="jmt.engine.random.EmpiricalEntry" name="EmpiricalEntry">
              <subParameter classPath="java.lang.String" name="stationName"><value>Sink</value></subParameter>
              <subParameter classPath="java.lang.Double" name="probability"><value>1.0</value></subParameter>
            </subParameter>
          </subParameter>
        </subParameter>
      </parameter>
    </section>
  </node>
  <node name="Sink"><section className="JobSink"/></node>
  <measure alpha="0.01" name="Q1_U" nodeType="station" precision="0.03" referenceNode="Q1" referenceUserClass="" type="Utilization" verbose="false"/>
  <measure alpha="0.01" name="Q1_X" nodeType="station" precision="0.03" referenceNode="Q1" referenceUserClass="" type="Throughput" verbose="false"/>
  <measure alpha="0.01" name="Q1_R" nodeType="station" precision="0.03" referenceNode="Q1" referenceUserClass="" type="Response Time" verbose="false"/>
  <connection source="Source" target="Q1"/>
  <connection source="Q1" target="Sink"/>
</sim>
```

### Generalisation rules applied by `pmif2jsim.etl`

| Item | Rule | Cites |
|---|---|---|
| `sim/@name` | QNM name | FR-013 |
| `sim/@seed` | `seed` param (default 42 set by the chain) | FR-015, A-13 |
| `sim/@maxSamples`, `disableStatisticStop` | `1000000`, `false` | A-13 |
| `userClass` | one per OpenWorkload, PMIF order, `type="open"`, `priority="0"`, `referenceSource="Source"` | FR-013 |
| Every `array="true"` per-class parameter | one `refClass` + `subParameter` pair **per userClass, in userClass order**, at every node | research R-5 |
| Source `ServiceStrategy` lambda | `arrivalParameters[0]` (λ) | FR-013, A-8 |
| Source `RoutingStrategy` | `EmpiricalStrategy` from `Workload.transits` | FR-013 |
| Server `ServiceStrategy` lambda | `1 / serviceTime` of ServiceRequest (w, k); `1.0` if w does not visit k (never used) | FR-013, A-8 |
| Server `RoutingStrategy` | `EmpiricalStrategy` with one `EmpiricalEntry` per `Transit` (stationName = target name, probability); `RandomStrategy` if w does not visit k | FR-008, FR-013 |
| `numberOfVisits` | `1` for every class (repeated visits are expressed by routing, A-5) | A-5 |
| Queue | `size=-1` (unbounded), `dropStrategy=drop`, `FCFSstrategy`, `TailStrategy`; Server `maxJobs=1` | A-8 |
| `measure` | per Server: `<name>_U` Utilization, `<name>_X` Throughput, `<name>_R` Response Time; `alpha=0.01`, `precision=0.03`, aggregate | FR-015, A-13, A-14 |
| `connection` | one per Arc, `source`/`target` = node names | FR-013 |
| Numbers | EOL `Real.toString()` (Java `Double.toString`, valid `xs:double`) | — |

Must hold (checked by `tests/python/test_pmif2jsim.py`): XSD-valid; `xsi:noNamespaceSchemaLocation`
present on `<sim>` (JMT crashes without it, R-4); one `node` per server + `Source` + `Sink`; one
`userClass` per open workload; 3 measures per server; `seed` recorded.

## Results written by JMT (`jmt-model.jsim-result.jsim`)

Verified sample (M/M/1, seed 42) — stored as `tests/fixtures/jmt/mm1-result.jsim`:

```xml
<solutions xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" logDecimalSeparator="" logDelimiter="" logPath=""
           modelDefinitionPath="." modelName="mm1" solutionMethod="simulation" xsi:noNamespaceSchemaLocation="SIMmodeloutput.xsd">
  <measure alfa="0.01" analyzedSamples="81920" class="" discardedSamples="285" lowerLimit="0.4930003500491881" maxSamples="1000000"
           meanValue="0.5040241014954092" nodeType="station" precision="0.03" station="Q1" successful="true" type="Utilization" upperLimit="0.5150478529416304"/>
  <measure ... station="Q1" type="Throughput" meanValue="0.5024099027416631" .../>
  <measure ... station="Q1" type="Response Time" meanValue="2.0102017912170314" .../>
</solutions>
```

- The attribute is `type` (JMT 1.5.0 output), **not** `measureType` as in `SIMmodeloutput.xsd`;
  the file is therefore checked structurally, not with that XSD (R-6).
- `simulate` fails if any (server, type) of the model has no `measure` with `class=""` and a
  numeric `meanValue`.

## JMT invocation (by `simulate.py`)

```text
cwd = <out>
/usr/bin/java -Djava.awt.headless=true -Djava.io.tmpdir=<out>/.jmt/tmp -Duser.home=<out>/.jmt/home \
  -cp inputs/JMT-singlejar-1.5.0.jar jmt.commandline.Jmt sim jmt-model.jsim -seed <sim/@seed>
timeout 240 s; stdout → jmt-stdout.log, stderr → jmt-stderr.log
```
