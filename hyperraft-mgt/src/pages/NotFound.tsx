import { history, useIntl } from "@umijs/max";
import { Button, Result } from "antd";

export default function NotFound() {
	const intl = useIntl();
	return (
		<Result
			status="404"
			title="404"
			subTitle={intl.formatMessage({ id: "notFound.title" })}
			extra={
				<Button type="primary" onClick={() => history.push("/")}>
					{intl.formatMessage({ id: "notFound.home" })}
				</Button>
			}
		/>
	);
}
