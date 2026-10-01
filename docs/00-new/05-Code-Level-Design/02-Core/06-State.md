# State

```java
public interface ApplicationState {
}

public interface StateMachine<S extends ApplicationState> {
    void apply(Command command);
    <R> R query(Query<R> query);
}
```

`StateMachine` does not publish events or perform network I/O.
